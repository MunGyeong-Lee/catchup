package com.moon.catchup.service.auth;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.auth.SocialAuthResultVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;

/** 소셜 로그인과 현재 계정 연동을 시작하고 완료한다. */
public interface SocialAuthService {
    /** @return 이미 연결된 소셜 전용 계정의 탈퇴 재인증 주소 */
    public String startWithdrawal(SocialProvider provider, String origin, String browserId, UserSessionVo session);

    /** @return 탈퇴 전용 시도를 한 번 소비해 발급한 세션별 확인값 */
    public UUID completeWithdrawal(SocialProvider provider, String origin, String browserId, String state,
                                   String code, boolean cancelled, UserSessionVo session);

    /**
     * 인증 요청을 등록하고 해당 제공자의 동의 주소를 만든다.
     * @param provider 인증 제공자
     * @param origin 로컬 출처 검증을 통과한 요청 Origin
     * @param browserId HttpOnly 쿠키로 발급할 난수
     * @param session 연동할 세션. 로그인은 null
     * @return 인증 주소
     * @throws ApiException 미설정 제공자 또는 진행 가능한 요청 수 초과
     */
    public String start(SocialProvider provider, String origin, String browserId, UserSessionVo session);

    /**
     * 제공자, 브라우저, 요청 출처와 로그인 세션을 확인한 뒤 인증 코드를 한 번만 교환한다.
     * @param provider 콜백 제공자
     * @param origin 검증된 로컬 출처
     * @param browserId 브라우저 확인 쿠키
     * @param state 일회용 요청 식별자
     * @param code 인증 코드. 취소 시 null
     * @param cancelled 사용자가 거절했거나 제공자 오류가 있는 경우
     * @param session 현재 로그인 세션 또는 null
     * @return 로그인·연동 세션 또는 통합 동의 미리보기
     * @throws ApiException 인증 거절, 만료, 계정 충돌 또는 세션 변경
     */
    public SocialAuthResultVo complete(SocialProvider provider, String origin, String browserId, String state,
                                  String code, boolean cancelled, UserSessionVo session);
}
