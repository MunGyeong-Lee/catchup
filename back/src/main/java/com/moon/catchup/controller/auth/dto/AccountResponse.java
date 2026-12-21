package com.moon.catchup.controller.auth.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.auth.UserSessionVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 로그인한 사용자의 공개 계정 정보를 반환한다. */
@Getter
@Schema(description = "Catchup 계정")
public final class AccountResponse {
    /** 사용자 식별자 */
    @JsonProperty("user_id")
    @Schema(description = "계정 UUID")
    private final UUID userId;

    /** 계정 이메일 */
    @Schema(description = "계정 이메일. 소셜 제공자가 미제공하거나 다른 계정과 중복되면 null", nullable = true)
    private final String email;

    /** 표시 이름 */
    @Schema(description = "이름 또는 닉네임", nullable = true, maxLength = 50)
    private final String name;

    /** 프로필 사진 주소 */
    @JsonProperty("profile_image_url")
    @Schema(description = "제공자 HTTPS 이미지 주소", nullable = true)
    private final String profileImageUrl;

    /** 세션 만료 시각 */
    @JsonProperty("expires_at")
    @Schema(description = "UTC 만료 시각. 가입 직후에는 null", nullable = true)
    private final Instant expiresAt;

    /**
     * 세션 식별자와 인증 원문을 제외한 계정 정보를 담는다.
     * @param vo 인증 서비스 결과
     */
    private AccountResponse(UserSessionVo vo) {
        this.userId = vo.getUserId();
        this.email = vo.getEmail();
        this.name = vo.getName();
        this.profileImageUrl = vo.getProfileImageUrl();
        this.expiresAt = vo.getExpiresAt();
    }

    /**
     * 계정 응답을 만든다.
     * @param vo 인증 서비스 결과
     * @return 공개할 계정 정보
     */
    public static AccountResponse from(UserSessionVo vo) {
        return new AccountResponse(vo);
    }
}
