package com.moon.catchup.controller.auth.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.auth.AccountMergeVo;
import com.moon.catchup.domain.auth.SocialProvider;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 통합 전 사용자에게 제공자와 두 계정의 자료 수를 표시한다. */
@Getter
@Schema(description = "소셜 인증 후 별도 통합 확인이 필요한 경우")
public final class AccountMergeResponse {
    @JsonProperty("merge_token")
    @Schema(description = "5분 동안 같은 세션에서만 사용할 확인값")
    private final UUID mergeToken;
    @Schema(description = "연동 대상")
    private final SocialProvider provider;
    @Schema(description = "현재 일반 회원의 자료 수")
    private final MergeCountsResponse current;
    @Schema(description = "원본 소셜 회원의 자료 수")
    private final MergeCountsResponse incoming;
    @JsonProperty("expires_at")
    @Schema(description = "통합 확인 만료 시각")
    private final Instant expiresAt;

    private AccountMergeResponse(AccountMergeVo vo) {
        this.mergeToken = vo.getToken();
        this.provider = vo.getProvider();
        this.current = MergeCountsResponse.from(vo.getCurrent());
        this.incoming = MergeCountsResponse.from(vo.getIncoming());
        this.expiresAt = vo.getExpiresAt();
    }

    /** @return 내부 계정과 연동 UUID를 제외한 통합 확인용 정보 */
    public static AccountMergeResponse from(AccountMergeVo vo) {
        return new AccountMergeResponse(vo);
    }
}
