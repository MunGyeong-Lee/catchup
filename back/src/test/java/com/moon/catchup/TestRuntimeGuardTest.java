package com.moon.catchup;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** 운영 앱을 기동하지 않고 일반 배포와 검증 프로필의 경계를 확인한다. */
public class TestRuntimeGuardTest {
    @Test
    public void permitsProductionInOrdinaryCiEnvironment() {
        MockEnvironment environment = new MockEnvironment().withProperty("CI", "true")
                .withProperty("spring.profiles.active", "prod");
        assertDoesNotThrow(() -> TestRuntimeGuard.verifyProductionSettings(environment));
    }

    @Test
    public void rejectsMixedProfilesAndAgentLaunchers() {
        for (String profile : List.of("test", "prod,test", "integration-test", "e2e", "isolated")) {
            MockEnvironment environment = new MockEnvironment().withProperty("spring.profiles.active", profile);
            assertThrows(IllegalStateException.class, () -> TestRuntimeGuard.verifyProductionSettings(environment));
        }
        for (String key : List.of("ORCA_AGENT_SESSION_ID", "CODEX_SESSION_ID", "CODEX_CI", "CATCHUP_TEST_SOCKET")) {
            MockEnvironment environment = new MockEnvironment().withProperty(key, "present");
            assertThrows(IllegalStateException.class, () -> TestRuntimeGuard.verifyProductionSettings(environment));
        }
    }
}
