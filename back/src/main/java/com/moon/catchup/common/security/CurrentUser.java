package com.moon.catchup.common.security;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.moon.catchup.domain.auth.UserSessionVo;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/** Spring Security에서 검증한 요청자와 백그라운드 작업의 소유자를 읽는다. */
public final class CurrentUser {
    /** 정적 접근만 허용한다. */
    private CurrentUser() {
    }

    /** @return 인증된 요청자. 인증 전 또는 시스템 작업은 null */
    public static UserSessionVo session() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof UserSessionVo user ? user : null;
    }

    /** @return 요청자 식별자. 요청자 없는 시스템 작업은 null */
    public static UUID id() {
        UserSessionVo user = session();
        return user == null ? null : user.getUserId();
    }

    /** @return 브라우저 세션 식별자. 내부 작업은 null */
    public static UUID sessionId() {
        UserSessionVo user = session();
        return user == null ? null : user.getSessionId();
    }

    /** @return 세션 만료 시각. 내부 작업은 null */
    public static Instant expiresAt() {
        UserSessionVo user = session();
        return user == null ? null : user.getExpiresAt();
    }

    /**
     * 검증된 계정으로 새 보안 컨텍스트를 구성한다.
     * @param user DB와 토큰에서 검증한 계정
     */
    public static void authenticate(UserSessionVo user) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        SecurityContextHolder.setContext(context);
    }

    /**
     * DB에서 확인한 작업 소유자로만 처리하고, 오류 시에도 기존 컨텍스트를 복구한다.
     * @param userId 작업 소유자
     * @param action 외부 요청과 독립적으로 실행할 작업
     */
    public static void runAs(UUID userId, Runnable action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        try {
            authenticate(UserSessionVo.of(Objects.requireNonNull(userId), null, null, null));
            action.run();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
