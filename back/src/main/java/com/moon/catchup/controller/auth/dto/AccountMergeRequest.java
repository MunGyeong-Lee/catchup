package com.moon.catchup.controller.auth.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 통합을 시작한 일반 회원의 재인증과 최종 동의를 받는다. */
@Getter
@Schema(description = "계정 통합 확인")
public final class AccountMergeRequest {
    /** 일회용 확인값 */
    @JsonProperty("merge_token")
    @Schema(description = "소셜 연동 인증에서 발급한 통합 확인값")
    @NotNull
    private UUID mergeToken;

    /** 일반 계정 비밀번호 */
    @Schema(description = "현재 일반 회원 비밀번호", accessMode = Schema.AccessMode.WRITE_ONLY)
    @NotBlank
    @Size(max = 128)
    private String password;

    /** 통합 동의 */
    @Schema(description = "통합에 동의하면 MERGE", allowableValues = "MERGE")
    @NotNull
    @Pattern(regexp = "MERGE")
    private String confirmation;
}
