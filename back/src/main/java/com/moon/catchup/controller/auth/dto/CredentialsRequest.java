package com.moon.catchup.controller.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 회원가입과 로그인에 필요한 자격 증명을 받는다. */
@Getter
@Schema(description = "이메일 로그인 정보")
public final class CredentialsRequest {
    /** 계정 이메일 */
    @Schema(description = "대소문자를 구별하지 않는 계정 이메일", maxLength = 254)
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;

    /** 로그인 비밀번호 */
    @Schema(description = "10~128자 비밀번호", format = "password", accessMode = Schema.AccessMode.WRITE_ONLY)
    @NotBlank
    @Size(min = 10, max = 128)
    private String password;
}
