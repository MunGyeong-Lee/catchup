package com.moon.catchup.service.ai;

import com.moon.catchup.domain.ai.AiConnectionManagementVo;
import java.util.UUID;

/** 한 로컬 설치에서 공유하는 현재 AI 연결을 관리한다. */
public interface AiConnectionManagementService {
    /**
     * 새 등록의 브라우저 로그인을 접수하고 진행 상태를 반환한다.
     *
     * @return 기존 연결 상태와 로그인 진행 상태
     */
    public AiConnectionManagementVo startSignIn();

    /**
     * 현재 등록에 발급된 클라이언트로 동일 계정의 브라우저 재인증을 접수한다.
     *
     * @return 기존 연결 상태와 로그인 진행 상태
     */
    public AiConnectionManagementVo startReauthentication();

    /**
     * 지정한 로그인 또는 재인증의 콜백 대기를 취소한다.
     * 이미 응답했거나 다른 시도인 경우 진행 상태를 변경하지 않는다.
     * @param signInId 화면에서 확인한 인증 시도 식별자
     * @return 취소 처리 후 현재 연결 상태
     */
    public AiConnectionManagementVo cancelSignIn(UUID signInId);

    /**
     * 저장된 현재 연결과 진행 상태를 조회한다.
     *
     * @return 원격 제공자 호출을 수행하지 않고 읽은 상태
     */
    public AiConnectionManagementVo getStatus();

    /**
     * 현재 연결의 자격을 로컬에서 제거한 다음 원격 폐기를 시도한다.
     *
     * @return 보호 저장소에 확정된 해제 상태 또는 등록 없음 상태
     */
    public AiConnectionManagementVo disconnect();
}
