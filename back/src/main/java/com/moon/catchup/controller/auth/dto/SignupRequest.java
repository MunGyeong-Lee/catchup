package com.moon.catchup.controller.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 일반 회원의 자격 증명과 선택한 이름을 받는다. */
@Getter
@Schema(description = "일반 회원가입")
public final class SignupRequest extends CredentialsRequest {
    /** 사용자 이름 또는 닉네임 */
    @Schema(description = "이름 또는 닉네임. 공백만 있으면 생략", maxLength = 50)
    @Size(max = 50)
    private String name;
}
