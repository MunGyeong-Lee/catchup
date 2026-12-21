package com.moon.catchup.service.auth;

import java.util.UUID;

import com.moon.catchup.domain.auth.AccountMergeVo;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;

/** 일반 회원이 직접 인증한 소셜 전용 계정을 통합한다. */
public interface AccountMergeService {
    /**
     * 제공자가 확인한 ID로만 통합 가능 여부를 판단한다.
     * @param session 현재 일반 계정 세션
     * @param provider 로그인 제공자
     * @param profile 인증된 프로필
     * @return 다른 계정에 연결한 경우 동의 정보, 신규 연결이면 null
     */
    public AccountMergeVo preview(UserSessionVo session, SocialProvider provider, SocialProfileVo profile);

    /**
     * 비밀번호를 재검증하고 소셜 계정의 모든 소유권을 한 트랜잭션에서 이전한다.
     * @param session 연동 시작 세션
     * @param token 미리보기 확인값
     * @param password 현재 일반 회원의 비밀번호
     */
    public void confirm(UserSessionVo session, UUID token, String password);

    /** 현재 세션에 발급된 확인값을 취소한다. */
    public void cancel(UserSessionVo session);
}
