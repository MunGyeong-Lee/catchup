package com.moon.catchup.controller.ai.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.moon.catchup.domain.ai.AiAccountConnectionStatus;
import com.moon.catchup.domain.ai.AiConnectionManagementVo;
import com.moon.catchup.domain.ai.AiConnectionOperationStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import lombok.Getter;

/** 브라우저에서 표시할 현재 AI 연결과 작업 상태를 반환한다. */
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "로그인한 Catchup 계정의 ChatGPT 연결 상태")
public final class AiConnectionStatusResponse {
    /** 현재 연결의 생성 권한과 자격 상태 */
    @Schema(description = "등록 없음, 플랜 권한 미부여, 갱신 또는 재로그인 필요, 생성 가능, 해제 상태를 구분합니다.")
    private final AiAccountConnectionStatus connectionStatus;

    /** 이 백엔드에서의 관리 작업 상태 */
    @Schema(description = "로그인·해제 진행과 마지막 작업 결과입니다. 백엔드 재시작 시 IDLE로 초기화됩니다.")
    private final AiConnectionOperationStatus operationStatus;

    /** 저장된 자격으로 생성할 수 있는지 여부 */
    @Schema(description = "READY 상태이며 현재 연결에서 확인된 사용 한도 초과가 없으면 true입니다.")
    private final boolean generationAvailable;

    /** 현재 프로세스에서 확인한 계정·연결별 AI 사용 한도 초과 여부 */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    @Schema(description = "현재 프로세스에서 해당 계정과 연결의 명시적 AI 한도 오류만 true로 표시합니다. "
            + "조회, 인증 성공, 일반 오류는 안내를 유지합니다. 재시도할 수 있으며 같은 연결의 AI 요청 성공, "
            + "연결 해제, 로그아웃, 다른 계정으로 로그인 또는 서버 재기동 시 해제됩니다. 프로세스 간 공유하지 않습니다. "
            + "동일 연결의 요청은 순서대로 처리하며 로그아웃이나 계정 전환 전 진행 중이던 요청의 늦은 결과는 반영하지 않습니다.")
    private final boolean usageLimitReached;

    /** 인증 시도 식별자 */
    @Schema(description = "콜백 대기 중에만 반환하는 취소 대상 식별자입니다.")
    private final UUID signInId;

    /** 콜백 만료 시각 */
    @Schema(description = "콜백 대기 만료 시각입니다. Unix 밀리초 단위입니다.")
    private final Long signInExpiresAt;

    private AiConnectionStatusResponse(AiConnectionManagementVo status) {
        this.signInId = status.getSignInId();
        this.signInExpiresAt = status.getSignInExpiresAt();
        this.connectionStatus = status.getConnectionStatus();
        this.operationStatus = status.getOperationStatus();
        this.generationAvailable = status.isGenerationAvailable();
        this.usageLimitReached = status.isUsageLimitReached();
    }

    /**
     * 내부 연결 상태를 HTTP 응답 데이터로 변환한다.
     *
     * @param status 연결 및 관리 작업 상태
     * @return 브라우저 표시용 데이터
     */
    public static AiConnectionStatusResponse from(AiConnectionManagementVo status) {
        return new AiConnectionStatusResponse(status);
    }
}
