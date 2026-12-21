package com.moon.catchup.service.auth;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.auth.SocialAttemptVo;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 로컬 서버에서만 유효한 인증 시도를 저장하고 인증 결과를 계정에 적용한다.
 * <p>제공자 호출 중에는 DB 트랜잭션과 인증 요청 보관함의 잠금을 잡지 않는다.
 * 서버를 재시작하면 진행 중인 인증은 처음부터 다시 시작한다.
 */
@Service
@RequiredArgsConstructor
public class SocialAuthServiceImpl implements SocialAuthService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SocialProviderClient socialProviderClient;
    private final SocialAccountService socialAccountService;
    private final Map<String, SocialAttemptVo> attempts = new HashMap<>();

    /** {@inheritDoc} */
    @Override
    public String start(SocialProvider provider, String origin, String browserId, UserSessionVo session) {
        if (!this.socialProviderClient.isConfigured(provider)) throw new ApiException(ErrorCode.SOCIAL_DISABLED);
        String state = nonce();
        String redirectUri = origin + "/oauth/" + provider.getSlug() + "/callback";
        SocialAttemptVo attempt = SocialAttemptVo.of(provider, redirectUri, browserId, nonce(),
                session == null ? null : session.getSessionId());
        String url = this.socialProviderClient.authorizationUrl(provider, redirectUri, state, attempt.getVerifier());
        synchronized (this.attempts) {
            Instant now = Instant.now();
            this.attempts.values().removeIf(existing -> !existing.getExpiresAt().isAfter(now));
            if (this.attempts.size() >= 1024) throw new ApiException(ErrorCode.SOCIAL_BUSY);
            this.attempts.put(state, attempt);
        }
        return url;
    }

    /** {@inheritDoc} */
    @Override
    public UserSessionVo complete(SocialProvider provider, String origin, String browserId, String state,
                                  String code, boolean cancelled, UserSessionVo session) {
        UUID sessionId = session == null ? null : session.getSessionId();
        SocialAttemptVo attempt;
        synchronized (this.attempts) {
            attempt = this.attempts.get(state);
            if (attempt == null || attempt.getProvider() != provider || !attempt.getBrowserId().equals(browserId)
                    || !attempt.getRedirectUri().startsWith(origin + "/")) {
                throw new ApiException(ErrorCode.SOCIAL_INVALID_STATE);
            }
            this.attempts.remove(state);
        }
        if (!attempt.getExpiresAt().isAfter(Instant.now()) || !Objects.equals(attempt.getSessionId(), sessionId)) {
            throw new ApiException(ErrorCode.SOCIAL_INVALID_STATE);
        }
        if (cancelled) throw new ApiException(ErrorCode.SOCIAL_CANCELLED);
        if (code == null || code.isBlank()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        SocialProfileVo profile = this.socialProviderClient.exchange(provider, attempt.getRedirectUri(), state,
                attempt.getVerifier(), code);
        if (session == null) return this.socialAccountService.login(provider, profile);
        this.socialAccountService.link(session, provider, profile);
        return session;
    }

    /** @return URL과 쿠키에 사용할 수 있는 256비트 난수 */
    private static String nonce() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
