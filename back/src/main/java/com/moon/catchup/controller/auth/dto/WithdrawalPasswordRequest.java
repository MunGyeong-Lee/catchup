package com.moon.catchup.controller.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 탈퇴를 위한 현재 비밀번호를 받는다. */
@Getter
@Schema(description = "탈퇴 본인 확인")
public final class WithdrawalPasswordRequest {
    /** 현재 비밀번호 */
    @Schema(description = "로그인 비밀번호", accessMode = Schema.AccessMode.WRITE_ONLY)
    @NotBlank
    @Size(max = 128)
    private String password;
}
