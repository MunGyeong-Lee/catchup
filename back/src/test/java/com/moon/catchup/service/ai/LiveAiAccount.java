package com.moon.catchup.service.ai;

import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import java.util.function.BiConsumer;

/** 격리 검증에서 로컬 계정과 외부 AI에 접근하는 실행 경로를 차단한다. */
public final class LiveAiAccount {
    private LiveAiAccount() {
    }

    /**
     * 환경변수가 주어져도 계정 저장소를 열기 전에 중단한다.
     * @param evaluation 연결과 제공자를 사용하는 합성 입력 검증
     * @throws IllegalStateException 실계정 테스트를 요청한 경우
     */
    public static void run(BiConsumer<AiInstallationConnectionVo, OpenAiParagraphGenerationProvider> evaluation) {
        throw new IllegalStateException("Live AI accounts are unavailable in isolated tests");
    }
}
