package com.moon.catchup.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.mock.env.MockEnvironment;

/** 폐기용 PostgreSQL의 물리 연결, 권한 경계와 풀 재대여를 검증한다. */
public class IsolatedDatabaseTest {
    private static final String URL_TOKEN = "jdbc:catchup:isolated";

    /** URL 및 인증 옵션을 거부하며 DriverManager에 일반 PostgreSQL 드라이버가 노출되지 않는다. */
    @Test
    public void rejectsExternalJdbcSettingsBeforeDialing() {
        IsolatedPostgresDriver driver = new IsolatedPostgresDriver();
        String foreignUrl = "jdbc:postgresql://invalid.invalid:5432/foreign";
        assertFalse(driver.acceptsURL(foreignUrl));
        assertThrows(SQLException.class, () -> driver.connect(foreignUrl, new Properties()));
        assertThrows(SQLException.class, () -> driver.connect(null, new Properties()));
        assertThrows(SQLException.class, () -> DriverManager.getDriver(foreignUrl));
        Properties settings = new Properties();
        settings.setProperty("currentSchema", "public");
        assertThrows(SQLException.class, () -> driver.connect(URL_TOKEN, settings));
    }

    /** 설정 로더보다 앞선 단계에서 별도 연결, 초기화 자격증명과 서버 주소 지정을 거절한다. */
    @Test
    public void rejectsAlternateConnectionSettings() {
        IsolatedDatabaseEnvironment guard = new IsolatedDatabaseEnvironment();
        for (String key : List.of("spring.datasource.url", "spring.datasource.hikari.jdbc-url",
                "spring.datasource.hikari.data-source-properties.user", "spring.sql.init.username",
                "spring.sql.init.password", "spring.jpa.properties.hibernate.connection.url",
                "spring.config.import", "spring.config.additional-location", "server.address", "server.port")) {
            MockEnvironment environment = new MockEnvironment().withProperty(key, "forbidden");
            ApplicationEnvironmentPreparedEvent event = new ApplicationEnvironmentPreparedEvent(
                    new DefaultBootstrapContext(), new SpringApplication(IsolatedDatabaseTest.class),
                    new String[0], environment);
            IllegalStateException failure = assertThrows(IllegalStateException.class, () -> guard.onApplicationEvent(event));
            assertEquals("External configuration rejected", failure.getMessage(), key);
        }
    }

    /** 오인증 후에도 기존 검증 서버의 표식과 자격증명이 유지된다. */
    @Test
    public void rejectsWrongPasswordWithoutFallback() throws SQLException {
        SQLException failure = assertThrows(SQLException.class, IsolatedPostgresDriver::openWithInvalidPassword);
        assertEquals("28P01", failure.getSQLState());
        try (Connection connection = new IsolatedPostgresDriver().connect(URL_TOKEN, new Properties())) {
            assertMarker(connection);
        }
    }

    /** 스키마, 역할 및 DB 권한을 변경할 수 없고 검색 경로를 바꿔도 public을 쓸 수 없다. */
    @Test
    public void protectsPublicAndOtherDatabases(TestReporter reporter) throws SQLException {
        try (Connection connection = new IsolatedPostgresDriver().connect(URL_TOKEN, new Properties());
                Statement statement = connection.createStatement()) {
            reporter.publishEntry("temporaryPostgresPid", Long.toString(IsolatedPostgresDriver.getServerPid()));
            assertEquals("verification", connection.getSchema());
            assertMarker(connection);
            for (String sql : List.of("CREATE SCHEMA forbidden", "DROP SCHEMA verification CASCADE",
                    "CREATE TEMP TABLE forbidden(id integer)", "SET ROLE bootstrap", "SET ROLE marker_reader",
                    "SET ROLE pg_read_all_data", "CREATE ROLE forbidden", "CREATE DATABASE forbidden",
                    "SELECT * FROM public.isolation_marker", "DELETE FROM public.isolation_marker",
                    "CREATE TABLE public.forbidden(id integer)", "DROP SCHEMA public CASCADE")) {
                assertEquals("42501", assertThrows(SQLException.class, () -> statement.execute(sql)).getSQLState(), sql);
            }
            statement.execute("SET search_path TO public");
            assertEquals("42P01", assertThrows(SQLException.class,
                    () -> statement.execute("DELETE FROM isolation_marker")).getSQLState());
            assertMarker(connection);
            try (ResultSet privileges = statement.executeQuery("""
                    SELECT count(*) FROM pg_catalog.pg_database
                    WHERE datname <> current_database() AND has_database_privilege(datname, 'CONNECT')
                    """)) {
                assertTrue(privileges.next());
                assertEquals(0, privileges.getInt(1));
            }
        }
    }

    /** SQL로 변경된 풀 연결은 재대여에 실패하고 교체 연결은 기본 스키마로 복원된다. */
    @Test
    public void evictsContaminatedSessionAndVerifiesReplacement() throws SQLException {
        try (IsolatedDataSource pool = new IsolatedDataSource()) {
            pool.setMaximumPoolSize(1);
            pool.setJdbcUrl(URL_TOKEN);
            pool.setDriverClassName(IsolatedPostgresDriver.class.getName());
            try (Connection connection = pool.getConnection(); Statement statement = connection.createStatement()) {
                statement.execute("SET search_path TO verification, public");
            }
            SQLException failure = assertThrows(SQLException.class, pool::getConnection);
            assertEquals("Unexpected test database session", failure.getMessage());
            try (Connection replacement = pool.getConnection()) {
                assertEquals("verification", replacement.getSchema());
                assertMarker(replacement);
            }
        }
    }

    private static void assertMarker(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet marker = statement.executeQuery("SELECT isolation_audit.marker_intact()")) {
            assertTrue(marker.next());
            assertTrue(marker.getBoolean(1));
        }
    }
}
