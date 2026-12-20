package com.moon.catchup.service.auth;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.auth.AccountEntity;
import com.moon.catchup.domain.auth.SessionEntity;
import com.moon.catchup.domain.auth.SessionRevoked;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.auth.AccountRepository;
import com.moon.catchup.repository.auth.SessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 계정 인증과 세션의 발급·폐기를 같은 DB에서 처리한다. */
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {
    private final AccountRepository accountRepository;
    private final SessionRepository sessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher applicationEventPublisher;
    private volatile String missingAccountHash;

    /** {@inheritDoc} */
    @Override
    @Transactional
    public UserSessionVo signup(String email, String password) {
        String normalized = email.toLowerCase(Locale.ROOT);
        UUID id = UUID.randomUUID();
        if (this.accountRepository.create(id, normalized, this.passwordEncoder.encode(password)) == 0) {
            throw new ApiException(ErrorCode.EMAIL_ALREADY_REGISTERED);
        }
        return UserSessionVo.of(id, normalized, null, null);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public UserSessionVo login(String email, String password) {
        if (this.missingAccountHash == null) {
            this.missingAccountHash = this.passwordEncoder.encode(UUID.randomUUID().toString());
        }
        AccountEntity account = this.accountRepository.findByEmail(email.toLowerCase(Locale.ROOT)).orElse(null);
        String hash = account == null ? this.missingAccountHash : account.getPasswordHash();
        if (!this.passwordEncoder.matches(password, hash) || account == null) {
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS);
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        this.sessionRepository.deleteExpired(now);
        UUID sessionId = UUID.randomUUID();
        Instant expiresAt = now.plus(1, ChronoUnit.HOURS);
        this.sessionRepository.save(SessionEntity.builder().sessionId(sessionId).userId(account.getUserId())
                .expiresAt(expiresAt).build());
        return UserSessionVo.of(account.getUserId(), account.getEmail(), sessionId, expiresAt);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public UserSessionVo findSession(UUID sessionId, UUID userId) {
        return this.sessionRepository.findBySessionIdAndUserIdAndExpiresAtAfter(sessionId, userId, Instant.now())
                .flatMap(session -> this.accountRepository.findById(userId).map(account ->
                        UserSessionVo.of(userId, account.getEmail(), sessionId, session.getExpiresAt())))
                .orElse(null);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public boolean isActive(UUID sessionId, UUID userId) {
        return this.sessionRepository.findBySessionIdAndUserIdAndExpiresAtAfter(sessionId, userId, Instant.now()).isPresent();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void logout(UserSessionVo user) {
        this.sessionRepository.deleteById(user.getSessionId());
        this.applicationEventPublisher.publishEvent(new SessionRevoked(user.getSessionId()));
    }
}
