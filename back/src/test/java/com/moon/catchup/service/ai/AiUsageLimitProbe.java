package com.moon.catchup.service.ai;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiConnectionManagementVo;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository.LockedInstallation;
import com.moon.catchup.repository.ai.LocalAiConnectionCredentialRepository;

/** 부모 테스트의 합성 계정으로만 연결 상태를 조회하는 독립 JVM 진입점이다. */
public final class AiUsageLimitProbe {
    private AiUsageLimitProbe() {
    }

    /** 부모 파이프에서 실행 단계를 읽고 임시 홈을 확인한 뒤 상태 세 값만 출력한다.
     * @param args 외부 인자를 허용하지 않는다.
     * @throws Exception 실행 경계 위반 또는 합성 자격 검증 실패
     */
    public static void main(String[] args) throws Exception {
        Path home = Path.of(System.getProperty("user.home"));
        ProcessHandle parent = ProcessHandle.current().parent().orElseThrow();
        // macOS 런처가 추가할 수 있는 주 클래스 이름도 실제 진입점과 일치해야 한다.
        String mainClassKey = "JAVA_MAIN_CLASS_" + ProcessHandle.current().pid();
        String mainClass = System.getenv(mainClassKey);
        Set<String> allowed = Set.of("HOME", "__CF_USER_TEXT_ENCODING", mainClassKey);
        if (args.length != 0 || !allowed.containsAll(System.getenv().keySet())
                || !fixedTextEncoding(home).equals(System.getenv("__CF_USER_TEXT_ENCODING"))
                || (mainClass != null && !AiUsageLimitProbe.class.getName().equals(mainClass))
                || Arrays.stream(parent.info().arguments().orElseThrow())
                        .noneMatch("worker.org.gradle.process.internal.worker.GradleWorkerMain"::equals)
                || !home.toString().equals(System.getenv("HOME")) || !home.equals(Path.of("").toRealPath())
                || !home.equals(Path.of(System.getProperty("java.io.tmpdir")))
                || !home.equals(Path.of(System.getProperty("java.util.prefs.userRoot")))
                || !Files.getPosixFilePermissions(home).equals(PosixFilePermissions.fromString("rwx------"))
                || AiUsageLimitProbe.class.getResource("/application.yml") != null
                || AiUsageLimitProbe.class.getResource("/org/postgresql/Driver.class") != null) {
            throw new IllegalStateException("Invalid probe runtime");
        }
        try (DataInputStream input = new DataInputStream(System.in)) {
            long parentId = input.readLong();
            UUID userId = UUID.fromString(input.readUTF());
            UUID connectionId = UUID.fromString(input.readUTF());
            boolean first = input.readBoolean();
            if (input.read() != -1 || parent.pid() != parentId || !parent.isAlive()
                    || !home.getFileName().toString().equals("ai-restart-" + userId)) {
                throw new IllegalStateException("Invalid probe parent");
            }
            CurrentUser.runAs(userId, () -> verifyConnection(home, userId, connectionId, first));
        }
    }

    /**
     * macOS가 다른 UID의 인코딩 값을 자동 교체하므로 임시 홈 소유자와 고정 문자 설정만 조합한다.
     * @param home 부모가 만든 전용 임시 홈
     * @return 사용자 환경에서 상속하지 않는 문자 인코딩 값
     * @throws IOException 임시 홈 소유자를 읽을 수 없는 경우
     */
    public static String fixedTextEncoding(Path home) throws IOException {
        return "0x%X:0x0:0x0".formatted(Files.getAttribute(home, "unix:uid"));
    }

    /** 같은 설치와 연결을 확인하고 첫 실행에만 명시적인 한도 오류를 기록한다.
     * @param home 검증한 임시 홈
     * @param userId 합성 사용자
     * @param connectionId 합성 연결
     * @param first 합성 자격 생성과 한도 오류 주입 여부
     */
    private static void verifyConnection(Path home, UUID userId, UUID connectionId, boolean first) {
        LocalAiConnectionCredentialRepository repository = new LocalAiConnectionCredentialRepository(home.resolve("fixture"));
        // 외부 인증·브라우저·세션 조회를 구성하지 않는다. 자격 갱신도 허용하지 않는다.
        AiAccountConnectionService service = new AiAccountConnectionService(null, null, repository);
        AiConnectionManagementServiceImpl management = new AiConnectionManagementServiceImpl(
                service, repository, null, null, null);
        try {
            if (first) {
                saveFixture(repository, userId, connectionId);
            }
            AiConnectionCredentialsVo fixture = repository.loadConnection(connectionId).orElseThrow();
            if (!"synthetic-access".equals(fixture.getAccessToken()) || fixture.getRefreshToken() != null
                    || !"synthetic-id".equals(fixture.getIdToken())) {
                throw new IllegalStateException("Unexpected credentials");
            }
            AiInstallationConnectionVo saved = service.getGenerationConnection();
            if (!userId.equals(saved.getLocalUserId()) || !connectionId.equals(saved.getConnectionId())) {
                throw new IllegalStateException("Unexpected installation");
            }
            if (first) {
                try {
                    service.withPlanAccess(userId, connectionId, token -> {
                        throw new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT);
                    });
                    throw new AssertionError("Expected usage limit");
                } catch (ApiException failure) {
                    if (failure.getCode() != ErrorCode.AI_GENERATION_USAGE_LIMIT) throw failure;
                }
            }
            AiConnectionManagementVo status = management.getStatus();
            System.out.print(status.getConnectionStatus() + ":" + status.isUsageLimitReached()
                    + ":" + status.isGenerationAvailable());
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted probe", failure);
        } finally {
            management.stopSignInExecutor();
        }
    }

    /** 비어 있는 전용 저장소에 갱신 토큰 없는 합성 연결을 한 번만 저장한다.
     * @param repository 임시 홈의 자격 저장소
     * @param userId 합성 사용자
     * @param connectionId 합성 연결
     * @throws InterruptedException 자격 잠금 대기가 중단된 경우
     */
    private static void saveFixture(LocalAiConnectionCredentialRepository repository, UUID userId, UUID connectionId)
            throws InterruptedException {
        if (repository.loadInstallation().isPresent()) throw new IllegalStateException("Existing installation");
        try (LockedInstallation installation = repository.tryLockInstallation().orElseThrow()) {
            AiAccountIdentityVo identity = AiAccountIdentityVo.of(connectionId, userId, "fixture", "subject", "client");
            repository.withLock(connectionId, connection -> {
                connection.save(AiConnectionCredentialsVo.of(identity, "synthetic-access", null, "synthetic-id",
                        Instant.now().plusSeconds(3600), Set.of("chatgpt.tokens.use.direct")));
                return null;
            });
            installation.save(AiInstallationConnectionVo.of(userId, connectionId));
        }
    }
}
