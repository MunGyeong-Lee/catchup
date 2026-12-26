package com.moon.catchup.service.auth;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;

/** 현재 세션의 본인 확인과 최종 탈퇴를 분리한다. */
public interface WithdrawalService {
    /**
     * 현재 계정의 비밀번호를 확인하고 이전 확인값을 교체한다.
     * @param session 현재 로그인 세션
     * @param password 현재 비밀번호
     * @return 같은 세션에만 유효한 5분짜리 확인값
     * @throws ApiException 소셜 전용 계정, 비밀번호 불일치 또는 만료된 세션
     */
    public UUID verifyPassword(UserSessionVo session, String password);

    /**
     * 소셜 전용 계정이 재인증할 수 있는 기존 연동을 확인한다.
     * @param session 현재 로그인 세션
     * @param provider 선택한 제공자
     * @return 재인증에 사용할 연동 식별자
     * @throws ApiException 비밀번호가 있거나 해당 연동이 없는 경우
     */
    public UUID getLink(UserSessionVo session, SocialProvider provider);

    /**
     * 인증 시작 당시의 연동과 제공자 고유 ID를 대조한다.
     * @param session 인증을 시작한 세션
     * @param provider 인증 제공자
     * @param link 시작 시점의 연동 식별자
     * @param profile 서버에서 교환한 제공자 프로필
     * @return 해당 연동을 유지한 세션에서 5분간 유효한 확인값
     * @throws ApiException 연동 변경, 계정 불일치 또는 세션 만료
     */
    public UUID verifySocial(UserSessionVo session, SocialProvider provider, UUID link, SocialProfileVo profile);

    /**
     * 최종 동의와 일회성 확인을 검사하고 계정 자료를 영구 삭제한다.
     * @param session 현재 로그인 세션
     * @param token 같은 세션에서 발급한 확인값
     * @param confirmation 명시적인 영구 삭제 동의
     * @return 문서 이미지 정리 예약이 없고 다른 외부 파일 정리까지 완료했으면 true
     * @throws ApiException 확인 실패 또는 진행 중인 작업이 있는 경우. DB 변경을 롤백한다.
     */
    public boolean withdraw(UserSessionVo session, UUID token, String confirmation);
}
