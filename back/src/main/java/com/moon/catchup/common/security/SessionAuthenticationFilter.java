package com.moon.catchup.common.security;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.domain.auth.UserSessionVo;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Spring Security에서 인증 쿠키를 읽기 전에 로컬 요청 출처와 CSRF 조건을 검사한다. */
@RequiredArgsConstructor
public final class SessionAuthenticationFilter extends OncePerRequestFilter {
    private final Map<UUID, ReentrantReadWriteLock> requests = new HashMap<>();
    private volatile long withdrawalRevision;
    private final SessionToken sessionToken;
    private final int frontendPort;
    private final JsonMapper jsonMapper;

    /** {@inheritDoc} */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            if (!Boolean.TRUE.equals(request.getAttribute(LocalRequestPolicy.class.getName()))) {
                LocalRequestPolicy.validate(request, response, this.frontendPort);
            }
        } catch (ApiException exception) {
            this.reject(response, exception.getCode());
            return;
        }
        String token = readCookie(request.getCookies());
        if (token != null) {
            long revision = this.withdrawalRevision;
            UserSessionVo session = this.sessionToken.verify(token);
            if (session != null) {
                UUID owner = session.getUserId();
                // 진행 중인 업로드와 생성 접수까지 종료된 뒤에만 탈퇴 요청을 단독 실행한다.
                boolean withdrawing = "/api/auth/withdrawal/confirm".equals(request.getServletPath());
                Lock lock;
                synchronized (this.requests) {
                    ReentrantReadWriteLock gate = this.requests.computeIfAbsent(owner, id -> new ReentrantReadWriteLock());
                    lock = withdrawing ? gate.writeLock() : gate.readLock();
                    if (!lock.tryLock()) lock = null;
                }
                if (lock == null) {
                    this.reject(response, ErrorCode.WITHDRAWAL_BUSY);
                    return;
                }
                try {
                    // 최초 검증과 잠금 사이에 완료된 탈퇴를 반영한다.
                    if (revision != this.withdrawalRevision && this.sessionToken.verify(token) == null) {
                        this.reject(response, ErrorCode.UNAUTHENTICATED);
                        return;
                    }
                    CurrentUser.authenticate(session);
                    chain.doFilter(request, response);
                } finally {
                    synchronized (this.requests) {
                        if (withdrawing) this.withdrawalRevision++;
                        lock.unlock();
                        ReentrantReadWriteLock gate = this.requests.get(owner);
                        if (!gate.isWriteLocked() && gate.getReadLockCount() == 0) this.requests.remove(owner);
                    }
                }
                return;
            }
        }
        chain.doFilter(request, response);
    }

    /**
     * 중복된 인증 쿠키는 사용하지 않는다.
     * @param cookies 요청 쿠키
     * @return 단일 JWT 쿠키 값 또는 null
     */
    private static String readCookie(Cookie[] cookies) {
        String token = null;
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (SessionToken.COOKIE.equals(cookie.getName())) {
                    if (token != null) return null;
                    token = cookie.getValue();
                }
            }
        }
        return token;
    }

    /**
     * MVC 진입 전 거절된 요청도 공통 오류 응답을 사용한다.
     * @param response JSON 응답
     * @param error 인증 또는 접근 오류
     * @throws IOException 응답을 전송하지 못한 경우
     */
    public void reject(HttpServletResponse response, ErrorCode error) throws IOException {
        response.setStatus(error.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        this.jsonMapper.writeValue(response.getOutputStream(), ResponseVo.failure(error, Map.of()));
    }
}
