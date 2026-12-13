package com.moon.catchup.service.ai;

import java.time.Duration;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * OpenAI 계정 연결에 사용할 로컬 설치 및 콜백 설정을 제공한다.
 *
 * <p>설치 식별자 저장 경로와 콜백 대기 시간은 {@code catchup.ai.openai} 하위의
 * 설정을 생성자에 바인딩한다. 기본값은 {@code application.yml}에서 관리한다.
 */
@Getter
@RequiredArgsConstructor
@ConfigurationProperties(prefix = "catchup.ai.openai")
public final class OpenAiConnectionSettings {
    private final String preferencesPath;
    private final Duration callbackTimeout;
}
