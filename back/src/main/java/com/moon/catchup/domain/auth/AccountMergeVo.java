package com.moon.catchup.domain.auth;

import java.time.Instant;
import java.util.UUID;

import lombok.Getter;

/** 소셜 본인 확인 당시의 계정, 로그인 세션, 연동 및 자료 수를 고정한다. */
@Getter
public final class AccountMergeVo {
    private final UUID token;
    private final UUID target;
    private final UUID source;
    private final UUID link;
    private final SocialProvider provider;
    private final MergeCountsVo current;
    private final MergeCountsVo incoming;
    private final Instant expiresAt;

    private AccountMergeVo(UserSessionVo session, SocialAccountEntity social, MergeCountsVo current,
                           MergeCountsVo incoming) {
        this.token = UUID.randomUUID();
        this.target = session.getUserId();
        this.source = social.getUserId();
        this.link = social.getSocialAccountId();
        this.provider = social.getProvider();
        this.current = current;
        this.incoming = incoming;
        this.expiresAt = Instant.now().plusSeconds(300);
    }

    /** @return 세션과 외부 인증 결과에만 유효한 5분짜리 확인 요청 */
    public static AccountMergeVo of(UserSessionVo session, SocialAccountEntity social, MergeCountsVo current,
                                    MergeCountsVo incoming) {
        return new AccountMergeVo(session, social, current, incoming);
    }
}
