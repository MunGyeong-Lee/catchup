package com.moon.catchup.controller.auth;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.common.security.SessionToken;
import com.moon.catchup.controller.auth.dto.AccountResponse;
import com.moon.catchup.controller.auth.dto.CredentialsRequest;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.service.auth.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Catchup 계정 등록과 인증 쿠키의 발급 및 삭제를 담당한다. */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController implements AuthDocs {
    private final AuthService authService;
    private final SessionToken sessionToken;

    /** 회원가입 */
    @Override
    @PostMapping(path = "/signup", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseVo signup(@Valid @RequestBody CredentialsRequest req) {
        return ResponseVo.buildResponse(AccountResponse.from(this.authService.signup(req.getEmail(), req.getPassword())));
    }

    /** 로그인 */
    @Override
    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo login(@Valid @RequestBody CredentialsRequest req, HttpServletRequest request,
                            HttpServletResponse response) {
        UserSessionVo user = this.authService.login(req.getEmail(), req.getPassword());
        response.setHeader(HttpHeaders.SET_COOKIE, cookie(this.sessionToken.issue(user), request.isSecure()));
        return ResponseVo.buildResponse(AccountResponse.from(user));
    }

    /** 로그인 계정 조회 */
    @Override
    @GetMapping("/me")
    public ResponseVo me() {
        return ResponseVo.buildResponse(AccountResponse.from(CurrentUser.session()));
    }

    /** 로그아웃 */
    @Override
    @PostMapping("/logout")
    public ResponseVo logout(HttpServletRequest request, HttpServletResponse response) {
        this.authService.logout(CurrentUser.session());
        response.setHeader(HttpHeaders.SET_COOKIE, cookie("", request.isSecure()));
        return ResponseVo.buildResponse();
    }

    /**
     * 자바스크립트에서 읽을 수 없는 호스트 전용 쿠키를 설정한다.
     * @param token 서명된 토큰 또는 삭제할 때 빈 값
     * @param secure HTTPS 요청 여부
     * @return Set-Cookie 헤더
     */
    private static String cookie(String token, boolean secure) {
        return ResponseCookie.from(SessionToken.COOKIE, token).httpOnly(true).secure(secure)
                .sameSite("Strict").path("/api").maxAge(token.isEmpty() ? 0 : 3600).build().toString();
    }
}
