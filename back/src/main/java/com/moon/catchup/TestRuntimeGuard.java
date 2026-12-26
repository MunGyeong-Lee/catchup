package com.moon.catchup;

import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.event.ApplicationStartingEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.util.ClassUtils;

/**
 * IDE가 테스트 리소스를 누락해도 운영 설정 로딩 전에 혼합 기동을 거부한다.
 * <p>일반 운영 클래스패스에는 검증용 드라이버나 JUnit이 없으며 별도 옵션을 요구하지 않는다.
 */
public final class TestRuntimeGuard implements ApplicationListener<ApplicationStartingEvent>, Ordered {
    private static final String TEST_LISTENER = "com.moon.catchup.support.IsolatedDatabaseEnvironment";

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    /** 테스트 클래스패스에서는 검증용 Gradle 작업과 초기화 리스너가 모두 필요하다. */
    @Override
    public void onApplicationEvent(ApplicationStartingEvent event) {
        ClassLoader loader = getClass().getClassLoader();
        boolean testRuntime = ClassUtils.isPresent("org.junit.jupiter.api.Test", loader)
                || loader.getResource("com/moon/catchup/support/IsolatedPostgresDriver.class") != null
                || System.getProperty("catchup.test.launcher") != null
                || System.getenv("CATCHUP_TEST_SOCKET") != null;
        if (testRuntime && (!"classpath:/isolated.yml".equals(System.getProperty("spring.config.location"))
                || !isTestLauncher()
                || ClassUtils.isPresent("org.postgresql.Driver", loader)
                || event.getSpringApplication().getListeners().stream()
                        .noneMatch(listener -> listener.getClass().getName().equals(TEST_LISTENER)))) {
            throw new IllegalStateException("Missing isolated test launcher");
        }
    }

    /** 운영 설정 파일을 읽기 전에 작업 세션과 명시적인 검증 프로필 혼용을 차단한다. */
    public static void verifyProductionEntry(String[] args) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new SimpleCommandLinePropertySource(args));
        verifyProductionSettings(environment);
    }

    /** CI 표시만으로 일반 배포를 차단하지 않고 검증용 설정과 작업 세션을 구분한다. */
    public static void verifyProductionSettings(Environment environment) {
        for (String key : List.of("CODEX_SESSION_ID", "CODEX_CI", "ORCA_AGENT_SESSION_ID", "CATCHUP_TEST_SOCKET",
                "CATCHUP_E2E_USER_ID", "CATCHUP_RUN_LIVE_SIWC", "catchup.test.launcher", "catchup.test.legacy")) {
            if (environment.containsProperty(key)) {
                throw new IllegalStateException("Production entry is unavailable during verification");
            }
        }
        for (String name : List.of("spring.profiles.active", "spring.profiles.include", "spring.profiles.default",
                "spring.config.name", "spring.config.location", "spring.config.additional-location", "spring.config.import")) {
            String value = environment.getProperty(name, "").toLowerCase(Locale.ROOT);
            if (value.matches("(?s).*(^|[^a-z0-9])(test|tests|isolated|e2e|integration)([^a-z0-9]|$).*")) {
                throw new IllegalStateException("Mixed application launch rejected");
            }
        }
    }

    private static boolean isTestLauncher() {
        String launcher = System.getProperty("catchup.test.launcher");
        return "test".equals(launcher) || "bootTestRun".equals(launcher);
    }
}
