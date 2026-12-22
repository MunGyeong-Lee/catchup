package com.moon.catchup.service.ai;

import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.repository.ai.LocalAiConnectionCredentialRepository;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BiConsumer;

/** 선택 실행하는 생성 테스트를 명시한 Catchup 테스트 계정에 한정한다. */
public final class LiveAiAccount {
    private LiveAiAccount() {
    }

    /**
     * 지정한 계정의 보호 연결을 확인하고 예외가 발생해도 원래 인증 문맥을 복구한다.
     * @param evaluation 연결과 제공자를 사용하는 합성 입력 검증
     * @throws IllegalStateException 테스트 계정 UUID가 없거나 연결이 등록되지 않은 경우
     */
    public static void run(BiConsumer<AiInstallationConnectionVo, OpenAiParagraphGenerationProvider> evaluation) {
        String accountId = System.getenv("CATCHUP_E2E_USER_ID");
        if (accountId == null || !accountId.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new IllegalStateException("Set CATCHUP_E2E_USER_ID to the linked Catchup test account UUID.");
        }
        CurrentUser.runAs(UUID.fromString(accountId), () -> {
            LocalAiConnectionCredentialRepository repository = new LocalAiConnectionCredentialRepository();
            if (repository.loadInstallation().filter(saved -> saved.getConnectionId() != null).isEmpty()) {
                throw new IllegalStateException("Connect ChatGPT for the specified Catchup test account first.");
            }
            OpenAiConnectionSettings settings = new OpenAiConnectionSettings("com/moon/catchup/ai", Duration.ofMinutes(5));
            AiAccountConnectionService service =
                    new AiAccountConnectionService(new OpenAiAccountConnector(), settings, repository);
            evaluation.accept(service.getGenerationConnection(), new OpenAiParagraphGenerationProvider(service));
        });
    }
}
