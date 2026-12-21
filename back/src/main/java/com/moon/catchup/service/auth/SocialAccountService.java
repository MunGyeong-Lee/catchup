package com.moon.catchup.service.auth;

import java.util.Set;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;

/** 제공자가 확인한 고유 식별자를 Catchup 계정의 로그인 수단으로 관리한다. */
public interface SocialAccountService {
    /**
     * 연결된 계정으로 로그인하거나 신규 소셜 계정을 만든다.
     * 이메일이 기존 회원과 일치해도 자동으로 연결하지 않는다.
     * @param provider 인증한 제공자
     * @param profile 서버가 제공자에서 조회한 계정 정보
     * @return 1시간 동안 유효한 Catchup 세션
     * @throws ApiException 기존 계정에서 먼저 연결해야 하거나 동시에 다른 계정에 연결된 경우
     */
    public UserSessionVo login(SocialProvider provider, SocialProfileVo profile);

    /**
     * 현재 로그인한 회원에게 한 제공자의 로그인 수단을 추가한다.
     * @param session 인증을 시작한 세션
     * @param provider 인증한 제공자
     * @param profile 서버가 제공자에서 조회한 계정 정보
     * @return 프로필을 보충한 현재 세션
     * @throws ApiException 세션이 만료됐거나 이미 사용 중인 연결인 경우
     */
    public UserSessionVo link(UserSessionVo session, SocialProvider provider, SocialProfileVo profile);

    /**
     * 현재 회원에게 다른 로그인 수단이 있는 경우에만 연결을 제거한다.
     * @param session 인증된 세션
     * @param provider 연결을 해제할 제공자
     * @throws ApiException 세션이나 연결이 없거나 마지막 로그인 수단인 경우
     */
    public void unlink(UserSessionVo session, SocialProvider provider);

    /**
     * 회원이 연결한 제공자를 조회한다.
     * @param userId 로그인 계정 식별자
     * @return 연결된 제공자 집합
     */
    public Set<SocialProvider> getLinkedProviders(UUID userId);

    /**
     * 일반 로그인이 가능한 계정인지 확인한다.
     * @param userId 로그인 계정 식별자
     * @return 비밀번호가 등록되어 있는지 여부
     */
    public boolean hasPassword(UUID userId);
}
