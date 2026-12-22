package com.moon.catchup.controller.auth;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.common.security.SessionToken;
import com.moon.catchup.controller.auth.dto.AccountMergeResponse;
import com.moon.catchup.controller.auth.dto.AccountResponse;
import com.moon.catchup.controller.auth.dto.SocialCallbackRequest;
import com.moon.catchup.controller.auth.dto.SocialListResponse;
import com.moon.catchup.controller.auth.dto.SocialProviderResponse;
import com.moon.catchup.controller.auth.dto.SocialStartResponse;
import com.moon.catchup.controller.auth.dto.WithdrawalProofResponse;
import com.moon.catchup.domain.auth.SocialAttemptVo;
import com.moon.catchup.domain.auth.SocialAuthResultVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.service.auth.SocialAccountService;
import com.moon.catchup.service.auth.SocialAuthService;
import com.moon.catchup.service.auth.SocialProviderClient;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 브라우저의 소셜 로그인 및 현재 계정 연동 요청을 처리한다. */
@RestController
@RequestMapping("/api/auth/social")
@RequiredArgsConstructor
public class SocialAuthController implements SocialAuthDocs {
    private static final String BROWSER_COOKIE = "catchup_oauth";
    private final SocialAuthService socialAuthService;
    private final SocialAccountService socialAccountService;
    private final SocialProviderClient socialProviderClient;
    private final SessionToken sessionToken;

    /** 로그인 수단 조회 */
    @Override
    @GetMapping
    public ResponseVo list() {
        UUID userId = CurrentUser.id();
        Set<SocialProvider> linked = userId == null ? Set.of() : this.socialAccountService.getLinkedProviders(userId);
        List<SocialProviderResponse> providerList = Arrays.stream(SocialProvider.values())
                .map(provider -> new SocialProviderResponse(provider, this.socialProviderClient.isConfigured(provider),
                        linked.contains(provider))).toList();
        return ResponseVo.buildResponse(new SocialListResponse(providerList,
                userId != null && this.socialAccountService.hasPassword(userId)));
    }

    /** 소셜 로그인 시작 */
    @Override
    @PostMapping("/{provider}/login")
    public ResponseVo login(@PathVariable String provider, HttpServletRequest request, HttpServletResponse response) {
        if (CurrentUser.session() != null) throw new ApiException(ErrorCode.ACCESS_DENIED);
        return this.start(provider, request, response, null);
    }

    /** 로그인한 계정에 소셜 인증 수단 추가 */
    @Override
    @PostMapping("/{provider}/link")
    public ResponseVo link(@PathVariable String provider, HttpServletRequest request, HttpServletResponse response) {
        return this.start(provider, request, response, CurrentUser.session());
    }

    /** 회원 탈퇴 소셜 재인증 시작 */
    @Override
    @PostMapping("/{provider}/withdrawal")
    public ResponseVo withdrawal(@PathVariable String provider, HttpServletRequest request, HttpServletResponse response) {
        String browserId = UUID.randomUUID().toString();
        String url = this.socialAuthService.startWithdrawal(providerOf(provider), request.getHeader(HttpHeaders.ORIGIN),
                browserId, CurrentUser.session());
        response.addHeader(HttpHeaders.SET_COOKIE, browserCookie(provider, browserId, request.isSecure()));
        return ResponseVo.buildResponse(new SocialStartResponse(url));
    }

    /** 소셜 로그인, 연동 또는 탈퇴 재인증 완료 */
    @Override
    @PostMapping(path = "/{provider}/callback", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo callback(@PathVariable String provider, @Valid @RequestBody SocialCallbackRequest req,
                               @CookieValue(name = BROWSER_COOKIE, required = false) String browserId,
                               HttpServletRequest request, HttpServletResponse response) {
        UserSessionVo current = CurrentUser.session();
        if (req.getState().startsWith("withdraw.")) {
            UUID token = this.socialAuthService.completeWithdrawal(providerOf(provider), request.getHeader(HttpHeaders.ORIGIN),
                    browserId, req.getState(), req.getCode(), req.getError() != null, current);
            response.addHeader(HttpHeaders.SET_COOKIE, browserCookie(provider, "", request.isSecure()));
            return ResponseVo.buildResponse(new WithdrawalProofResponse(token));
        }
        SocialAuthResultVo result = this.socialAuthService.complete(providerOf(provider), request.getHeader(HttpHeaders.ORIGIN),
                browserId, req.getState(), req.getCode(), req.getError() != null, current);
        if (current == null) {
            response.addHeader(HttpHeaders.SET_COOKIE, SessionCookie.build(this.sessionToken.issue(result.getAccount()), request.isSecure()));
        }
        response.addHeader(HttpHeaders.SET_COOKIE, browserCookie(provider, "", request.isSecure()));
        if (result.getMerge() != null) return ResponseVo.buildResponse(AccountMergeResponse.from(result.getMerge()));
        return ResponseVo.buildResponse(AccountResponse.from(result.getAccount()));
    }

    /** 소셜 계정 연동 해제 */
    @Override
    @DeleteMapping("/{provider}")
    public ResponseVo unlink(@PathVariable String provider) {
        this.socialAccountService.unlink(CurrentUser.session(), providerOf(provider));
        return ResponseVo.buildResponse();
    }

    /**
     * 인증 시작 요청과 브라우저를 제공자별 쿠키로 연결한다.
     * @param provider 소문자 제공자 코드
     * @param request 로컬 요청
     * @param response 브라우저 식별 쿠키 응답
     * @param current 연동할 세션 또는 null
     * @return 이동할 인증 주소
     */
    private ResponseVo start(String provider, HttpServletRequest request, HttpServletResponse response, UserSessionVo current) {
        String browserId = UUID.randomUUID().toString();
        String url = this.socialAuthService.start(providerOf(provider), request.getHeader(HttpHeaders.ORIGIN), browserId, current);
        response.addHeader(HttpHeaders.SET_COOKIE, browserCookie(provider, browserId, request.isSecure()));
        return ResponseVo.buildResponse(new SocialStartResponse(url));
    }

    /**
     * 허용된 제공자만 선택한다.
     * @param slug 경로의 소문자 코드
     * @return 지원하는 인증 제공자
     * @throws ApiException 지원하지 않는 코드인 경우
     */
    private static SocialProvider providerOf(String slug) {
        return Arrays.stream(SocialProvider.values()).filter(provider -> provider.getSlug().equals(slug)).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_REQUEST));
    }

    /**
     * 인증 코드를 전달하는 API에만 단기 쿠키를 보낸다.
     * @param provider 검증한 제공자 코드
     * @param value 브라우저 식별자 또는 삭제 시 빈 값
     * @param secure HTTPS 여부
     * @return 쿠키 응답 값
     */
    private static String browserCookie(String provider, String value, boolean secure) {
        return ResponseCookie.from(BROWSER_COOKIE, value).path("/api/auth/social/" + provider + "/callback")
                .maxAge(value.isEmpty() ? 0 : SocialAttemptVo.LIFETIME_SECONDS).sameSite("Strict")
                .httpOnly(true).secure(secure).build().toString();
    }
}
