package com.moon.catchup.controller.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 제공자가 브라우저 복귀 경로로 전달한 일회용 인증 결과를 받는다. */
@Getter
@Schema(description = "소셜 인증 완료 요청")
public final class SocialCallbackRequest {
    /** 인증 요청 식별자 */
    @Schema(description = "인증 시작 시 받은 일회용 state")
    @NotBlank
    @Size(max = 128)
    private String state;

    /** 제공자 인증 코드 */
    @Schema(description = "제공자 인증 코드. 취소 시 생략", accessMode = Schema.AccessMode.WRITE_ONLY)
    @Size(max = 4096)
    private String code;

    /** 제공자 거절 코드 */
    @Schema(description = "동의 거절 시 반환된 오류")
    @Size(max = 256)
    private String error;
}
