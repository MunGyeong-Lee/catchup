package com.moon.catchup.controller.auth.dto;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 탈퇴 최종 확인에 필요한 일회성 확인값을 반환한다. */
@Getter
@RequiredArgsConstructor
@Schema(description = "탈퇴 재인증 성공")
public final class WithdrawalProofResponse {
    /** 본인 확인값 */
    @Schema(description = "현재 세션에서 5분간 유효한 일회성 UUID")
    private final UUID token;
}
