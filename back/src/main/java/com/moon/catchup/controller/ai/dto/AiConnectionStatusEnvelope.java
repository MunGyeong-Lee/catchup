package com.moon.catchup.controller.ai.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.common.http.ErrorCode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** OpenAPI에서 연결 상태의 공통 정상 응답 구조를 설명한다. */
@Getter
@AllArgsConstructor
@Schema(description = "ChatGPT 연결 관리 성공 응답")
public final class AiConnectionStatusEnvelope {
    @Schema(description = "성공 응답에서 null인 오류 코드")
    private final ErrorCode error;

    @JsonProperty("error_message")
    @Schema(description = "성공 응답에서 null인 오류 메시지")
    private final String errorMessage;

    @Schema(description = "현재 연결과 작업 상태")
    private final AiConnectionStatusResponse response;
}
