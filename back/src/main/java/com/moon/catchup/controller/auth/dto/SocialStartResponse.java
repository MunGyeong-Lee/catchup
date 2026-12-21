package com.moon.catchup.controller.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** 인증을 진행할 제공자 URL을 반환한다. */
@Getter
@AllArgsConstructor
@Schema(description = "소셜 로그인 또는 연결 시작 결과")
public final class SocialStartResponse {
    /** 인증 페이지 */
    @JsonProperty("authorization_url")
    @Schema(description = "브라우저가 이동할 제공자 동의 주소")
    private final String authorizationUrl;
}
