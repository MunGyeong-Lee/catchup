package com.moon.catchup.controller.auth.dto;

import com.moon.catchup.domain.auth.SocialProvider;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** 인증 제공자의 사용 가능 여부와 현재 사용자의 연동 상태를 반환한다. */
@Getter
@AllArgsConstructor
@Schema(description = "소셜 로그인 제공자")
public final class SocialProviderResponse {
    @Schema(description = "제공자 이름")
    private final SocialProvider provider;
    @Schema(description = "서버에 앱 설정이 있는지 여부")
    private final boolean configured;
    @Schema(description = "현재 계정에 연결됐는지 여부")
    private final boolean linked;
}
