package com.moon.catchup.controller.auth.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** 현재 계정의 로그인 수단을 표시한다. */
@Getter
@AllArgsConstructor
@Schema(description = "로그인 수단 목록")
public final class SocialListResponse {
    @Schema(description = "로그인 제공자별 상태")
    private final List<SocialProviderResponse> items;
    @JsonProperty("password_enabled")
    @Schema(description = "일반 로그인 가능 여부. 비로그인 시 false")
    private final boolean passwordEnabled;
}
