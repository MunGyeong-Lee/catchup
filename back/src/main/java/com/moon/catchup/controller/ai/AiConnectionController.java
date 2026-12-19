package com.moon.catchup.controller.ai;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.ai.dto.AiConnectionStatusResponse;
import com.moon.catchup.service.ai.AiConnectionManagementService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 로컬 설치에서 공유하는 AI 연결의 관리 요청을 처리한다. */
@RestController
@RequestMapping("/api/ai/connection")
@RequiredArgsConstructor
public class AiConnectionController implements AiConnectionDocs {
    private final AiConnectionManagementService aiConnectionManagementService;

    /**
     * AI 연결 및 재연결 시작
     *
     * @return 202 Accepted와 현재 연결 및 로그인 진행 상태
     * @throws ApiException 다른 관리 작업이 진행 중이거나, 보호 저장소를 사용할 수 없거나 로그인 작업을 접수할 수 없는 경우
     */
    @Override
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseVo startSignIn() {
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.startSignIn()));
    }

    /**
     * 현재 AI 연결 재인증
     *
     * @return 202 Accepted와 현재 연결 및 재인증 진행 상태
     * @throws ApiException 다른 관리 작업이 진행 중이거나, 현재 등록이 없거나, 보호 저장소를 사용할 수 없거나 재인증 작업을 접수할 수 없는 경우
     */
    @Override
    @PostMapping("/reauthentication")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseVo startReauthentication() {
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.startReauthentication()));
    }

    /**
     * AI 인증 대기 취소
     * @param signInId 취소할 인증 시도 식별자
     * @return 현재 연결 및 관리 작업 상태
     * @throws ApiException 취소 처리 또는 상태 조회가 불가능한 경우
     */
    @Override
    @DeleteMapping("/sign-ins/{signInId}")
    public ResponseVo cancelSignIn(@PathVariable UUID signInId) {
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.cancelSignIn(signInId)));
    }

    /**
     * 현재 AI 연결 상태 조회
     *
     * @return 200 OK와 최근에 확정된 연결 상태 및 관리 작업 상태
     * @throws ApiException 보호 저장소에서 현재 연결 상태를 확인할 수 없는 경우
     */
    @Override
    @GetMapping
    public ResponseVo getStatus() {
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.getStatus()));
    }

    /**
     * 현재 AI 연결 해제
     *
     * @return 200 OK와 해제 결과 또는 등록 없음 상태
     * @throws ApiException 다른 관리 작업이 진행 중이거나, 보호 저장소에서 연결을 처리할 수 없거나 해제 작업이 중단된 경우
     */
    @Override
    @DeleteMapping
    public ResponseVo disconnect() {
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.disconnect()));
    }

    /**
     * AI 연결 정보 초기화
     * @return 200 OK와 미등록 상태
     * @throws ApiException 다른 관리 작업이 진행 중이거나 저장소를 변경할 수 없는 경우
     */
    @Override
    @DeleteMapping("/registration")
    public ResponseVo resetRegistration() {
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.resetRegistration()));
    }
}
