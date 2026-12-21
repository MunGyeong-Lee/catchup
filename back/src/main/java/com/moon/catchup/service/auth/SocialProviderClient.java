package com.moon.catchup.service.auth;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;

/** 소셜 로그인 인가 요청을 만들고 제공자 API에서 계정을 확인한다. */
public interface SocialProviderClient {
    /**
     * 제공자별 필수 앱 설정을 확인한다.
     * @param provider 로그인 제공자
     * @return 필수 설정이 모두 있으면 true
     */
    public boolean isConfigured(SocialProvider provider);

    /**
     * 브라우저가 방문할 인가 페이지 주소를 만든다.
     * @param provider 로그인 제공자
     * @param redirectUri 서버가 지정한 콜백 주소
     * @param state 요청 위조 방지용 난수
     * @param verifier 서버에 보관한 PKCE 검증값
     * @return 앱 비밀값과 검증값 원문을 제외한 인가 주소
     * @throws ApiException 앱 설정이 없는 경우
     */
    public String authorizationUrl(SocialProvider provider, String redirectUri, String state, String verifier);

    /**
     * 인가 코드를 토큰으로 교환하고 사용자 정보를 조회하되 토큰을 저장하지 않는다.
     * @param provider 로그인 제공자
     * @param redirectUri 인가 요청에 사용한 콜백 주소
     * @param state 서버에서 검증한 요청 식별값
     * @param verifier 인가 요청에 사용한 PKCE 검증값
     * @param code 제공자가 돌려준 일회성 인가 코드
     * @return 제공자 내 고유 식별자와 선택 이메일
     * @throws ApiException 설정 누락, 외부 요청 실패 또는 필수 응답값 누락 시
     */
    public SocialProfileVo exchange(SocialProvider provider, String redirectUri, String state, String verifier, String code);
}
