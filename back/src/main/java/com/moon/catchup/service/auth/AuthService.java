package com.moon.catchup.service.auth;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.auth.UserSessionVo;

/** 이메일 계정과 1시간 인증 세션을 관리한다. */
public interface AuthService {
    /**
     * 이메일을 소문자로 정규화하고 단방향 비밀번호 해시만 저장한다.
     * @param email 입력 이메일
     * @param password 검증된 비밀번호
     * @param name 선택한 이름 또는 닉네임
     * @return 세션 없는 신규 계정
     * @throws ApiException 이미 사용 중인 이메일인 경우
     */
    public UserSessionVo signup(String email, String password, String name);

    /**
     * 자격 증명을 확인하고 재발급할 수 없는 새 세션을 연다.
     * @param email 입력 이메일
     * @param password 입력 비밀번호
     * @return 계정과 세션
     * @throws ApiException 계정 또는 비밀번호가 일치하지 않는 경우
     */
    public UserSessionVo login(String email, String password);

    /**
     * 유효한 서명의 토큰을 저장된 세션과 대조한다.
     * @param sessionId 토큰에 기록한 세션
     * @param userId 토큰 주체
     * @return 로그인 정보 또는 만료·폐기 시 null
     */
    public UserSessionVo findSession(UUID sessionId, UUID userId);

    /**
     * 기존 스트림의 로그인 유효성을 확인한다.
     * @param sessionId 세션 식별자
     * @param userId 로그인 계정
     * @return 아직 만료·폐기되지 않았는지 여부
     */
    public boolean isActive(UUID sessionId, UUID userId);

    /**
     * 현재 세션을 폐기하고 연결 종료를 알린다.
     * @param user 인증된 세션
     */
    public void logout(UserSessionVo user);
}
