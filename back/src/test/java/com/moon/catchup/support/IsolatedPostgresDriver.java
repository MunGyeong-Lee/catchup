package com.moon.catchup.support;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverPropertyInfo;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * JVM이 직접 생성한 폐기용 PostgreSQL에만 물리 연결을 연다.
 * <p>Hikari가 이 클래스를 직접 생성한다. 일반 JDBC 드라이버는 부모 클래스 로더에서
 * 조회할 수 없으며 외부 URL, 사용자, 비밀번호, 연결 옵션을 전달하지 않는다.
 */
public final class IsolatedPostgresDriver implements Driver {
    private static final String URL_TOKEN = "jdbc:catchup:isolated";
    private static Database database;

    /** 지정된 토큰 외의 URL 또는 연결 옵션은 서버 기동 전에 거절한다. */
    @Override
    public Connection connect(String url, Properties properties) throws SQLException {
        if (!acceptsURL(url) || (properties != null && properties.propertyNames().hasMoreElements())) {
            throw new SQLException("External JDBC settings are forbidden");
        }
        return getDatabase().openConnection();
    }

    /** 풀에서 다시 빌리는 연결도 동일한 서버, 권한 및 검색 경로인지 확인한다. */
    public static void verifySession(Connection connection) throws SQLException {
        getDatabase().verifySession(connection);
    }

    /** 동일한 폐기용 서버에 오인증을 시도한다. 접속 대상이나 자격증명을 외부에서 받지 않는다. */
    public static Connection openWithInvalidPassword() throws SQLException {
        return getDatabase().openConnection("invalid");
    }

    /** SQL 초기화, Hibernate 및 스케줄러보다 먼저 전용 DB의 인증과 권한을 검증한다. */
    public static void verifyDatabase() {
        try (Connection connection = getDatabase().openConnection()) {
            if (!connection.isValid(5)) {
                throw new SQLException("Test database validation failed");
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Isolated test database unavailable", failure);
        }
    }

    /** 테스트가 DB를 사용한 경우에만 세션 종료 직전 표식과 서버 상태를 한 번 더 검증한다. */
    public static synchronized void verifyBeforeShutdown() {
        if (database != null) {
            verifyDatabase();
        }
    }

    /** 검증 보고서에는 비밀 없이 종료 확인에 필요한 서버 프로세스 번호만 남긴다. */
    public static long getServerPid() throws SQLException {
        return getDatabase().server.pid();
    }

    /** 최초 기동 실패나 서버 종료 후 다른 클러스터로 재연결하지 않는다. */
    private static synchronized Database getDatabase() throws SQLException {
        if (database == null) {
            database = new Database();
            database.start();
        }
        return database;
    }

    /** 관리자 인증은 자식 프로세스 안에서 끝내고 JVM은 검증 역할만 사용한다. */
    private static final class Database {
        private final String password = HexFormat.of().formatHex(new SecureRandom().generateSeed(32));
        private Process supervisor;
        private ProcessHandle server;
        private Driver driver;
        private int port;

        private void start() throws SQLException {
            try {
                Path script = Path.of(getClass().getResource("/isolated_postgres.py").toURI());
                URL archive = getClass().getResource("/isolated-postgres.jar.bin");
                URLClassLoader loader = new URLClassLoader(new URL[]{archive}, ClassLoader.getPlatformClassLoader());
                this.driver = (Driver) loader.loadClass("org.postgresql.Driver").getConstructor().newInstance();
                ProcessBuilder builder = new ProcessBuilder("/usr/bin/python3", "-I", script.toString());
                builder.environment().clear();
                this.supervisor = builder.start();
                Runtime.getRuntime().addShutdownHook(new Thread(this::stop, "stop-test-postgres"));
                this.supervisor.getOutputStream().write(("start\n" + this.password + "\n").getBytes(StandardCharsets.US_ASCII));
                this.supervisor.getOutputStream().flush();
                BufferedReader reader = this.supervisor.inputReader(StandardCharsets.US_ASCII);
                String endpoint = reader.readLine();
                if (endpoint == null) {
                    throw new IOException("PostgreSQL bootstrap failed");
                }
                String[] fields = endpoint.split(" ");
                this.port = Integer.parseInt(fields[0]);
                if (this.port < 49152 || this.port > 65535) {
                    throw new IOException("Invalid test port");
                }
                this.server = ProcessHandle.of(Long.parseLong(fields[1])).orElseThrow();
            } catch (Exception failure) {
                stop();
                throw new SQLException("Unable to start isolated PostgreSQL", failure);
            }
        }

        private void stop() {
            if (this.supervisor != null) {
                try {
                    this.supervisor.getOutputStream().close();
                    this.supervisor.waitFor(30, TimeUnit.SECONDS);
                } catch (IOException ignored) {
                    // 자식 프로세스가 이미 종료되어 파이프가 닫혔다.
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        /** 풀의 교체 연결도 인증과 세션 검증을 마친 후에만 호출자에게 전달한다. */
        private Connection openConnection() throws SQLException {
            return openConnection(this.password);
        }

        private Connection openConnection(String suppliedPassword) throws SQLException {
            if (this.server == null || !this.server.isAlive() || !this.supervisor.isAlive()) {
                throw new SQLException("Private PostgreSQL is unavailable");
            }
            Properties credentials = new Properties();
            credentials.setProperty("user", "verifier");
            credentials.setProperty("password", suppliedPassword);
            credentials.setProperty("sslmode", "disable");
            credentials.setProperty("gssEncMode", "disable");
            credentials.setProperty("logServerErrorDetail", "false");
            credentials.setProperty("requireAuth", "scram-sha-256");
            Connection connection = this.driver.connect("jdbc:postgresql://127.0.0.1:" + this.port + "/catchup_test", credentials);
            try {
                verifySession(connection);
                return connection;
            } catch (SQLException failure) {
                connection.close();
                throw failure;
            }
        }

        private void verifySession(Connection connection) throws SQLException {
            try (Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery("""
                            SELECT current_database() = 'catchup_test' AND session_user = 'verifier'
                                AND current_user = 'verifier' AND current_schema() = 'verification'
                                AND pg_catalog.current_setting('search_path') = 'verification'
                                AND isolation_audit.marker_intact()
                                AND NOT pg_catalog.has_database_privilege('catchup_test', 'CREATE,TEMP')
                                AND NOT pg_catalog.has_schema_privilege('public', 'USAGE,CREATE')
                                AND NOT pg_catalog.has_database_privilege('postgres', 'CONNECT')
                                AND pg_catalog.inet_server_addr() = '127.0.0.1'::inet, pg_catalog.inet_server_port()
                            """)) {
                if (!result.next() || !result.getBoolean(1) || result.getInt(2) != this.port
                        || !this.server.isAlive() || !this.supervisor.isAlive()) {
                    throw new SQLException("Unexpected test database session");
                }
            }
        }
    }

    @Override
    public boolean acceptsURL(String url) {
        return URL_TOKEN.equals(url);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties properties) {
        return new DriverPropertyInfo[0];
    }

    @Override
    public int getMajorVersion() {
        return 1;
    }

    @Override
    public int getMinorVersion() {
        return 0;
    }

    @Override
    public boolean jdbcCompliant() {
        return false;
    }

    @Override
    public Logger getParentLogger() {
        return Logger.getLogger(IsolatedPostgresDriver.class.getName());
    }
}
