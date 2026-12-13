package com.moon.catchup.controller.ai;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.ai.dto.AiConnectionStatusResponse;
import com.moon.catchup.service.ai.AiConnectionManagementService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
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
    private final AiConnectionRequestGuard aiConnectionRequestGuard;

    /**
     * 새 AI 연결 시작
     *
     * @param request 로컬 접속과 브라우저 출처를 검증할 요청
     * @param response 캐시 금지 헤더를 설정할 응답
     * @return 202 Accepted와 현재 연결 및 로그인 진행 상태
     * @throws ApiException 본문이나 쿼리가 있거나, 로컬 접속·출처 또는 CSRF 검증에 실패하거나,
     *         다른 관리 작업이 진행 중이거나, 보호 저장소를 사용할 수 없거나 로그인 작업을 접수할 수 없는 경우
     */
    @Override
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseVo startSignIn(HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validate(request, response, true);
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.startSignIn()));
    }

    /**
     * 현재 AI 연결 재인증
     *
     * @param request 로컬 접속과 브라우저 출처를 검증할 요청
     * @param response 캐시 금지 헤더를 설정할 응답
     * @return 202 Accepted와 현재 연결 및 재인증 진행 상태
     * @throws ApiException 본문이나 쿼리가 있거나, 로컬 접속·출처 또는 CSRF 검증에 실패하거나,
     *         다른 관리 작업이 진행 중이거나, 현재 등록이 없거나, 보호 저장소를 사용할 수 없거나 재인증 작업을 접수할 수 없는 경우
     */
    @Override
    @PostMapping("/reauthentication")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseVo startReauthentication(HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validate(request, response, true);
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.startReauthentication()));
    }

    /**
     * 현재 AI 연결 상태 조회
     *
     * @param request 로컬 접속과 브라우저 출처를 검증할 요청
     * @param response 캐시 금지 헤더를 설정할 응답
     * @return 200 OK와 최근에 확정된 연결 상태 및 관리 작업 상태
     * @throws ApiException 본문이나 쿼리가 있거나, 로컬 접속 또는 출처 검증에 실패하거나,
     *         보호 저장소에서 현재 연결 상태를 확인할 수 없는 경우
     */
    @Override
    @GetMapping
    public ResponseVo getStatus(HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validate(request, response, false);
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.getStatus()));
    }

    /**
     * 현재 AI 연결 해제
     *
     * @param request 로컬 접속과 브라우저 출처를 검증할 요청
     * @param response 캐시 금지 헤더를 설정할 응답
     * @return 200 OK와 해제 결과 또는 등록 없음 상태
     * @throws ApiException 본문이나 쿼리가 있거나, 로컬 접속·출처 또는 CSRF 검증에 실패하거나,
     *         다른 관리 작업이 진행 중이거나, 보호 저장소에서 연결을 처리할 수 없거나 해제 작업이 중단된 경우
     */
    @Override
    @DeleteMapping
    public ResponseVo disconnect(HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validate(request, response, true);
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.disconnect()));
    }
}
