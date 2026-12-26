package com.moon.catchup.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataOutputStream;
import java.io.File;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.SpringVersion;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;

/** 격리 Gradle 테스트 안에서 같은 합성 자격을 읽는 JVM 두 개를 순차 실행한다. */
public class AiUsageLimitRestartTest {
    /** 첫 JVM이 종료된 뒤 새 JVM에서 연결만 유지되고 한도 안내가 사라지는지 확인한다.
     * @param directory 실패 시에도 JUnit이 정리하는 전용 디렉터리
     * @throws Exception 실행 경계 또는 자식 프로세스 검증 실패
     */
    @Test
    public void clearsLimitAcrossProcesses(@TempDir(cleanup = CleanupMode.ALWAYS) Path directory) throws Exception {
        String launcherHome = System.getProperty("catchup.test.home");
        assertEquals("test", System.getProperty("catchup.test.launcher"));
        assertTrue(System.getProperty("org.gradle.test.worker") != null);
        assertTrue(launcherHome != null && launcherHome.equals(System.getenv("HOME"))
                && launcherHome.equals(System.getProperty("user.home")));
        assertEquals("classpath:/isolated.yml", System.getProperty("spring.config.location"));
        assertTrue(System.getenv("CATCHUP_TEST_SOCKET") == null
                && getClass().getResource("/isolated-postgres.jar.bin") != null
                && getClass().getResource("/org/postgresql/Driver.class") == null);

        UUID userId = UUID.randomUUID();
        UUID connectionId = UUID.randomUUID();
        Path home = Files.createDirectory(directory.resolve("ai-restart-" + userId),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))).toRealPath();
        assertEquals("READY:true:false", runProbe(home, userId, connectionId, true));
        assertEquals("READY:false:true", runProbe(home, userId, connectionId, false));
    }

    /** Gradle 워커의 전체 클래스패스와 리소스 디렉터리를 전달하지 않는다.
     * @return 테스트와 운영 클래스 출력 및 상태 조회에 필요한 라이브러리 경로
     * @throws URISyntaxException 클래스 위치를 경로로 변환할 수 없는 경우
     * @throws ClassNotFoundException 로깅 라이브러리가 누락된 경우
     */
    private static String probeClasspath() throws URISyntaxException, ClassNotFoundException {
        Set<String> entries = new LinkedHashSet<>();
        for (Class<?> type : new Class<?>[]{AiUsageLimitProbe.class, AiAccountConnectionService.class,
                SecurityContextHolder.class, ObjectProvider.class, SpringVersion.class, HttpHeaders.class,
                Class.forName("org.apache.commons.logging.LogFactory"), LoggerFactory.class}) {
            entries.add(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        }
        return String.join(File.pathSeparator, entries);
    }

    /** 자식 종료를 확인한 후에만 결과를 반환하며 시간 초과와 예외 시 프로세스를 강제 종료한다.
     * @param home 두 JVM이 공유하는 임시 홈
     * @param userId 합성 사용자 식별자
     * @param connectionId 합성 연결 식별자
     * @param first 첫 실행에서만 합성 자격을 저장하고 한도 오류를 발생시킬지 여부
     * @return 연결 상태, 한도 도달 여부, 생성 가능 여부
     * @throws Exception JVM 시작, 통신 또는 종료 확인 실패
     */
    private static String runProbe(Path home, UUID userId, UUID connectionId, boolean first) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-XX:-UsePerfData", "-XX:+DisableAttachMechanism",
                "-Duser.home=" + home, "-Djava.io.tmpdir=" + home, "-Djava.util.prefs.userRoot=" + home,
                "-cp", probeClasspath(), AiUsageLimitProbe.class.getName());
        builder.environment().clear();
        builder.environment().put("HOME", home.toString());
        builder.environment().put("__CF_USER_TEXT_ENCODING", AiUsageLimitProbe.fixedTextEncoding(home));
        builder.directory(home.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = builder.start();
        try {
            try (DataOutputStream input = new DataOutputStream(process.getOutputStream())) {
                input.writeLong(ProcessHandle.current().pid());
                input.writeUTF(userId.toString());
                input.writeUTF(connectionId.toString());
                input.writeBoolean(first);
            }
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "AI restart probe timed out");
            assertEquals(0, process.exitValue(), "AI restart probe failed");
            return new String(process.getInputStream().readNBytes(64), StandardCharsets.US_ASCII);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                assertTrue(process.waitFor(5, TimeUnit.SECONDS), "AI restart probe did not terminate");
            }
            process.getInputStream().close();
        }
    }
}
