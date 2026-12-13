package com.moon.catchup.domain.ai;

/** ChatGPT 연결의 플랜 사용 가능 여부, 자격 갱신 필요 여부, 해제 결과를 나타낸다. */
public enum AiAccountConnectionStatus {
    /** 이 설치에서 현재 연결을 등록한 적이 없다. */
    NOT_REGISTERED,
    /** 부여된 플랜 권한과 유효한 접근 토큰으로 요청할 수 있다. */
    READY,
    /** 만료된 접근 토큰을 저장된 갱신 토큰으로 갱신해야 한다. */
    REFRESH_REQUIRED,
    /** 로그인했지만 ChatGPT 플랜 사용 권한이 없다. */
    PLAN_USAGE_DISABLED,
    /** 연결을 사용하려면 다시 로그인해야 한다. */
    SIGN_IN_REQUIRED,
    /** 로컬에서는 사용을 중단했으며 제공자의 폐기 확인을 받지 못했다. */
    REVOCATION_UNCONFIRMED,
    /** 로컬 사용을 중단했고 제공자가 폐기를 확인했다. */
    REVOKED
}
