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
import com.moon.catchup.domain.auth.AccountMergeVo;
import com.moon.catchup.domain.auth.SocialAttemptVo;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialAuthResultVo;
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
    private final AccountMergeService accountMergeService;
    private final WithdrawalService withdrawalService;
    private final SocialProviderClient socialProviderClient;
    private final SocialAccountService socialAccountService;
    private final Map<String, SocialAttemptVo> attempts = new HashMap<>();

    /** {@inheritDoc} */
    @Override
    public String start(SocialProvider provider, String origin, String browserId, UserSessionVo session) {
        return this.startAttempt(provider, origin, browserId, session, null);
    }

    /** {@inheritDoc} */
    @Override
    public String startWithdrawal(SocialProvider provider, String origin, String browserId, UserSessionVo session) {
        return this.startAttempt(provider, origin, browserId, session, this.withdrawalService.getLink(session, provider));
    }

    /** 서버가 보관한 전체 state에 인증 목적과 최초 연동을 고정한다. */
    private String startAttempt(SocialProvider provider, String origin, String browserId, UserSessionVo session, UUID link) {
        if (!this.socialProviderClient.isConfigured(provider)) throw new ApiException(ErrorCode.SOCIAL_DISABLED);
        String state = (link != null ? "withdraw." : session == null ? "" : "link.") + nonce();
        String redirectUri = origin + "/oauth/" + provider.getSlug() + "/callback";
        SocialAttemptVo attempt = SocialAttemptVo.of(provider, redirectUri, browserId, nonce(),
                session == null ? null : session.getSessionId(), link);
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
    public SocialAuthResultVo complete(SocialProvider provider, String origin, String browserId, String state,
                                  String code, boolean cancelled, UserSessionVo session) {
        if (state.startsWith("withdraw.")) throw new ApiException(ErrorCode.SOCIAL_INVALID_STATE);
        SocialAttemptVo attempt = this.consume(provider, origin, browserId, state, code, cancelled, session);
        SocialProfileVo profile = this.socialProviderClient.exchange(provider, attempt.getRedirectUri(), state,
                attempt.getVerifier(), code);
        if (session == null) return SocialAuthResultVo.of(this.socialAccountService.login(provider, profile));
        AccountMergeVo merge = this.accountMergeService.preview(session, provider, profile);
        if (merge != null) return SocialAuthResultVo.of(merge);
        return SocialAuthResultVo.of(this.socialAccountService.link(session, provider, profile));
    }

    /** {@inheritDoc} */
    @Override
    public UUID completeWithdrawal(SocialProvider provider, String origin, String browserId, String state,
                                   String code, boolean cancelled, UserSessionVo session) {
        if (session == null || !state.startsWith("withdraw.")) throw new ApiException(ErrorCode.SOCIAL_INVALID_STATE);
        SocialAttemptVo attempt = this.consume(provider, origin, browserId, state, code, cancelled, session);
        SocialProfileVo profile = this.socialProviderClient.exchange(provider, attempt.getRedirectUri(), state,
                attempt.getVerifier(), code);
        return this.withdrawalService.verifySocial(session, provider, attempt.getWithdrawalLink(), profile);
    }

    /** 브라우저와 세션이 일치하는 서버 보관 요청만 한 번 소비한다. */
    private SocialAttemptVo consume(SocialProvider provider, String origin, String browserId, String state,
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
        return attempt;
    }

    /** @return URL과 쿠키에 사용할 수 있는 256비트 난수 */
    private static String nonce() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
