package com.moon.catchup.controller.ai;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.ai.dto.AiConnectionStatusEnvelope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;

/** 로컬 Catchup의 AI 연결 시작, 재인증, 조회, 해제 계약을 문서화한다. */
@Tag(name = "ChatGPT Connection")
@ApiResponse(responseCode = "400", description = "본문, 쿼리 문자열 또는 잘못된 인증 시도 식별자를 보낸 요청",
        content = @Content(schema = @Schema(implementation = ResponseVo.class)))
@ApiResponse(responseCode = "403", description = "로컬 주소, Host 또는 브라우저 출처 검증 실패",
        content = @Content(schema = @Schema(implementation = ResponseVo.class)))
@ApiResponse(responseCode = "503", description = "보호 저장소 또는 연결 관리 작업을 사용할 수 없음",
        content = @Content(schema = @Schema(implementation = ResponseVo.class)))
@ApiResponse(responseCode = "401", description = "Catchup 로그인 세션 누락, 만료 또는 로그아웃")
public interface AiConnectionDocs {
    /** 상태 변경 요청에 필요한 브라우저 출처 및 CSRF 검증 계약이다. */
    public static final String MUTATION_DESCRIPTION = "루프백 Catchup 화면과 일치하는 Origin과 "
            + "X-Catchup-Request 헤더가 필요합니다. 본문이나 쿼리 매개변수는 받지 않습니다. ";

    /**
     * 최초 연결과 해제 후 재연결을 문서화한다.
     *
     * @return 현재 연결과 로그인 진행 상태
     */
    @Operation(summary = "ChatGPT 연결 시작", description = MUTATION_DESCRIPTION
            + "로그인한 Catchup 계정에서 직접 연결해야 하며 이전 설치와 다른 사용자의 자격을 승계하지 않습니다. "
            + "로그아웃하거나 세션이 만료되면 대기 중인 인증을 취소합니다. "
            + "연결 해제 후에는 원격 폐기 확인 여부와 관계없이 기존 Client ID로 동일 계정에 다시 로그인합니다. "
            + "재연결 실패 시 새 등록을 만들지 않습니다. 그 외에는 새 등록을 시작하고 검증 후 현재 연결을 바꿉니다. "
            + "취소 또는 실패하면 기존 연결을 유지하며 상태 조회에서 결과를 확인할 수 있습니다.")
    @Parameter(in = ParameterIn.HEADER, name = "X-Catchup-Request", required = true,
            description = "교차 출처의 단순 요청으로 연결을 변경하지 못하게 하는 고정 헤더", schema = @Schema(allowableValues = "1"))
    @ApiResponse(responseCode = "202", description = "로그인 접수",
            content = @Content(schema = @Schema(implementation = AiConnectionStatusEnvelope.class)))
    @ApiResponse(responseCode = "409", description = "다른 연결 관리 작업 진행 중",
            content = @Content(schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo startSignIn();

    /**
     * 현재 연결의 재인증을 문서화한다.
     *
     * @return 현재 연결과 로그인 진행 상태
     */
    @Operation(summary = "현재 ChatGPT 연결 재인증", description = MUTATION_DESCRIPTION
            + "기존 등록을 사용해 재로그인하며 검증된 계정이 일치할 때 자격을 교체합니다.")
    @Parameter(in = ParameterIn.HEADER, name = "X-Catchup-Request", required = true,
            description = "교차 출처의 단순 요청으로 연결을 변경하지 못하게 하는 고정 헤더", schema = @Schema(allowableValues = "1"))
    @ApiResponse(responseCode = "202", description = "재인증 접수",
            content = @Content(schema = @Schema(implementation = AiConnectionStatusEnvelope.class)))
    @ApiResponse(responseCode = "404", description = "현재 등록 없음",
            content = @Content(schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "409", description = "다른 연결 관리 작업 진행 중",
            content = @Content(schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo startReauthentication();

    /**
     * 인증 대기 취소를 문서화한다.
     * @param signInId 상태 조회로 받은 인증 시도 식별자
     * @return 취소 요청 처리 후 현재 상태
     */
    @Operation(summary = "ChatGPT 인증 대기 취소", description = MUTATION_DESCRIPTION
            + "로그인 또는 재인증의 콜백 대기만 취소하고 저장된 연결을 유지합니다. "
            + "이미 응답한 인증이나 다른 시도에는 영향을 주지 않고 현재 상태를 반환합니다.")
    @Parameter(in = ParameterIn.HEADER, name = "X-Catchup-Request", required = true,
            description = "교차 출처의 단순 요청을 차단하는 고정 헤더", schema = @Schema(allowableValues = "1"))
    @ApiResponse(responseCode = "200", description = "취소 처리 후 현재 연결 및 작업 상태",
            content = @Content(schema = @Schema(implementation = AiConnectionStatusEnvelope.class)))
    public ResponseVo cancelSignIn(UUID signInId);

    /**
     * 현재 연결의 읽기 전용 조회를 문서화한다.
     *
     * @return 최근에 확정된 연결 상태와 진행 상태
     */
    @Operation(summary = "현재 ChatGPT 연결 상태 조회",
            description = "등록 없음, 플랜 권한 미부여, 유효한 자격, 갱신 또는 재로그인 필요, 해제 상태를 구분합니다. "
                    + "로그인과 원격 폐기 진행 중에도 최근 확정 상태를 반환합니다. "
                    + "생성 한도 초과 시 인증 상태는 유지하고 generationAvailable=false, usageLimitReached=true를 반환합니다. "
                    + "조회는 사용량을 원격 확인하지 않으며 사용자가 직접 생성을 재시도할 수 있습니다.")
    @ApiResponse(responseCode = "200", description = "현재 연결 및 작업 상태",
            content = @Content(schema = @Schema(implementation = AiConnectionStatusEnvelope.class)))
    public ResponseVo getStatus();

    /**
     * 현재 연결의 해제를 문서화한다.
     *
     * @return 로컬 해제 및 원격 폐기 확인 결과
     */
    @Operation(summary = "현재 ChatGPT 연결 해제", description = MUTATION_DESCRIPTION
            + "재연결에 필요한 등록 정보는 유지하고 로컬 토큰을 제거한 뒤 원격 폐기 확인 결과를 반환합니다. 등록이 없거나 이미 해제했으면 현재 상태를 반환합니다.")
    @Parameter(in = ParameterIn.HEADER, name = "X-Catchup-Request", required = true,
            description = "교차 출처의 단순 요청으로 연결을 변경하지 못하게 하는 고정 헤더", schema = @Schema(allowableValues = "1"))
    @ApiResponse(responseCode = "200", description = "해제 결과 또는 등록 없음",
            content = @Content(schema = @Schema(implementation = AiConnectionStatusEnvelope.class)))
    @ApiResponse(responseCode = "409", description = "다른 연결 관리 작업 진행 중",
            content = @Content(schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo disconnect();

    /**
     * 로그인 사용자의 ChatGPT 등록 초기화를 문서화한다.
     * @return 초기화 후 미등록 상태
     */
    @Operation(summary = "ChatGPT 연결 정보 초기화", description = MUTATION_DESCRIPTION
            + "현재 연결의 토큰을 폐기하고 원격 폐기 확인 여부와 관계없이 로컬 Client ID를 제거합니다. "
            + "로그인 사용자와 문서·생성 이력은 유지합니다. 다음 연결은 신규 등록입니다. "
            + "ChatGPT의 외부 앱 목록 삭제는 보장하지 않습니다. 이미 미등록이면 그대로 반환합니다.")
    @Parameter(in = ParameterIn.HEADER, name = "X-Catchup-Request", required = true,
            description = "교차 출처 요청 방지", schema = @Schema(allowableValues = "1"))
    @ApiResponse(responseCode = "200", description = "현재 연결 정보 없음(NOT_REGISTERED)",
            content = @Content(schema = @Schema(implementation = AiConnectionStatusEnvelope.class)))
    @ApiResponse(responseCode = "409", description = "다른 연결 관리 작업 진행 중",
            content = @Content(schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo resetRegistration();
}
