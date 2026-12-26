package com.moon.catchup.support;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.util.ClassUtils;

/** 테스트 클래스패스에서는 ConfigData가 운영 설정이나 .env를 열기 전에 검증 설정만 선택한다. */
public final class IsolatedDatabaseEnvironment implements ApplicationListener<ApplicationEnvironmentPreparedEvent>, Ordered,
        LauncherSessionListener {
    private static final String LOCATION = "classpath:/isolated.yml";

    private static volatile boolean junitStarted;

    /** SpringApplication을 거치지 않는 ConfigData 초기화와 직접 JDBC 테스트에도 적용한다. */
    @Override
    public void launcherSessionOpened(LauncherSession session) {
        verifyRuntime();
        if (!"test".equals(System.getProperty("catchup.test.launcher"))) {
            throw new IllegalStateException("Use Gradle test");
        }
        junitStarted = true;
    }

    /** 전체 테스트가 끝난 뒤에도 가짜 public 표식이 보존되었는지 확인한다. */
    @Override
    public void launcherSessionClosed(LauncherSession session) {
        IsolatedPostgresDriver.verifyBeforeShutdown();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    /** 외부 DB 또는 설정 파일 지정과 일반 PostgreSQL 드라이버 노출을 허용하지 않는다. */
    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        ConfigurableEnvironment environment = event.getEnvironment();
        verifyRuntime();
        boolean browser = "bootTestRun".equals(System.getProperty("catchup.test.launcher"));
        if ((!browser && !junitStarted) || (browser && System.getenv("CATCHUP_TEST_SOCKET") == null)) {
            throw new IllegalStateException("Missing verification entry point");
        }
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> properties) {
                for (String name : properties.getPropertyNames()) {
                    rejectExternalSetting(properties, name);
                }
            }
        }
        IsolatedPostgresDriver.verifyDatabase();
        environment.getPropertySources().addFirst(new MapPropertySource("isolatedDatabase",
                Map.of("spring.config.location", LOCATION,
                        "CATCHUP_OPENAI_PREFERENCES_PATH", "com/moon/catchup/test/" + UUID.randomUUID())));
    }

    /** 외부 설정의 대소문자 및 구분자 변형을 포함해 연결 및 서버 설정을 차단한다. */
    private void rejectExternalSetting(EnumerablePropertySource<?> source, String name) {
        String key = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if ("springconfiglocation".equals(key) && LOCATION.equals(source.getProperty(name))) {
            return;
        }
        if ("serverport".equals(key) && ("0".equals(String.valueOf(source.getProperty(name)))
                || "-1".equals(String.valueOf(source.getProperty(name))))) {
            return;
        }
        if (("springsqlinitmode".equals(key) && "never".equals(source.getProperty(name)))
                || ("springjpahibernateddlauto".equals(key) && "none".equals(source.getProperty(name)))) {
            return;
        }
        if (key.startsWith("springdatasource") || key.startsWith("springsql") || key.startsWith("springjpa")
                || key.startsWith("springconfig") || key.startsWith("springapplicationjson")
                || key.startsWith("springprofiles") || key.startsWith("server")
                || key.startsWith("hibernateconnection") || key.startsWith("jakartapersistencejdbc")) {
            throw new IllegalStateException("External configuration rejected");
        }
    }

    /** IDE가 일반 드라이버를 추가하거나 테스트 리소스를 누락하면 실행을 중단한다. */
    private void verifyRuntime() {
        String home = System.getProperty("catchup.test.home");
        if (home == null || !home.equals(System.getenv("HOME")) || !home.equals(System.getProperty("user.home"))
                || !LOCATION.equals(System.getProperty("spring.config.location"))
                || ClassUtils.isPresent("org.postgresql.Driver", getClass().getClassLoader())
                || getClass().getResource("/isolated-postgres.jar.bin") == null) {
            throw new IllegalStateException("Use the isolated Gradle test runtime");
        }
    }
}
