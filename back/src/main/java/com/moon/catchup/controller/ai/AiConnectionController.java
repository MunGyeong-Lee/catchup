package com.moon.catchup.controller.ai;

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

/** 로컬 설치에서 공유하는 ChatGPT 연결의 관리 요청을 처리한다. */
@RestController
@RequestMapping("/api/ai/connection")
@RequiredArgsConstructor
public class AiConnectionController implements AiConnectionDocs {
    private final AiConnectionManagementService aiConnectionManagementService;
    private final AiConnectionRequestGuard aiConnectionRequestGuard;

    /** 새 ChatGPT 연결 시작 */
    @Override
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseVo startSignIn(HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validate(request, response, true);
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.startSignIn()));
    }

    /** 현재 ChatGPT 연결 재인증 */
    @Override
    @PostMapping("/reauthentication")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseVo startReauthentication(HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validate(request, response, true);
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.startReauthentication()));
    }

    /** 현재 ChatGPT 연결 상태 조회 */
    @Override
    @GetMapping
    public ResponseVo getStatus(HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validate(request, response, false);
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.getStatus()));
    }

    /** 현재 ChatGPT 연결 해제 */
    @Override
    @DeleteMapping
    public ResponseVo disconnect(HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validate(request, response, true);
        return ResponseVo.buildResponse(AiConnectionStatusResponse.from(this.aiConnectionManagementService.disconnect()));
    }
}
