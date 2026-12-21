package com.moon.catchup.domain.auth;

import lombok.Getter;

/** 로그인·연동 완료와 별도 통합 동의가 필요한 응답을 구분한다. */
@Getter
public final class SocialAuthResultVo {
    private final UserSessionVo account;
    private final AccountMergeVo merge;

    private SocialAuthResultVo(UserSessionVo account, AccountMergeVo merge) {
        this.account = account;
        this.merge = merge;
    }

    /** @return 로그인하거나 연동한 계정 */
    public static SocialAuthResultVo of(UserSessionVo account) {
        return new SocialAuthResultVo(account, null);
    }

    /** @return 아직 소유권을 변경하지 않은 통합 확인 정보 */
    public static SocialAuthResultVo of(AccountMergeVo merge) {
        return new SocialAuthResultVo(null, merge);
    }
}
