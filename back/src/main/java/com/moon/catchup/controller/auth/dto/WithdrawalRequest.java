package com.moon.catchup.controller.auth.dto;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;

/** 본인 확인과 분리된 최종 삭제 의사를 받는다. */
@Getter
@Schema(description = "영구 삭제 최종 확인")
public final class WithdrawalRequest {
    /** 본인 확인값 */
    @Schema(description = "같은 세션에서 발급받은 일회성 UUID")
    @NotNull
    private UUID token;

    /** 최종 삭제 동의 */
    @Schema(description = "영구 삭제에 동의한 경우 DELETE", allowableValues = "DELETE")
    @NotNull
    @Pattern(regexp = "DELETE")
    private String confirmation;
}
