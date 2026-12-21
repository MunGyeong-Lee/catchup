package com.moon.catchup.controller.auth;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.auth.dto.WithdrawalPasswordRequest;
import com.moon.catchup.controller.auth.dto.WithdrawalProofResponse;
import com.moon.catchup.controller.auth.dto.WithdrawalRequest;
import com.moon.catchup.service.auth.WithdrawalService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 본인의 탈퇴 요청만 처리한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping(path = "/api/auth/withdrawal", consumes = MediaType.APPLICATION_JSON_VALUE)
public class WithdrawalController implements WithdrawalDocs {
    private final WithdrawalService withdrawalService;

    /** 탈퇴 비밀번호 확인 */
    @Override
    @PostMapping("/password")
    public ResponseVo password(@Valid @RequestBody WithdrawalPasswordRequest req) {
        return ResponseVo.buildResponse(new WithdrawalProofResponse(
                this.withdrawalService.verifyPassword(CurrentUser.session(), req.getPassword())));
    }

    /** 회원 탈퇴 최종 확인 */
    @Override
    @PostMapping("/confirm")
    public ResponseVo confirm(@Valid @RequestBody WithdrawalRequest req, HttpServletRequest request,
                              HttpServletResponse response) {
        if (!this.withdrawalService.withdraw(CurrentUser.session(), req.getToken(), req.getConfirmation())) {
            response.setStatus(HttpServletResponse.SC_ACCEPTED);
        }
        response.addHeader(HttpHeaders.SET_COOKIE, SessionCookie.build("", request.isSecure()));
        return ResponseVo.buildResponse();
    }
}
