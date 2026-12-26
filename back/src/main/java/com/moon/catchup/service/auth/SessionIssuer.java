package com.moon.catchup.service.auth;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.auth.AccountEntity;
import com.moon.catchup.domain.auth.SessionEntity;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.auth.SessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 일반 로그인과 소셜 로그인의 인증이 끝난 계정에 동일한 세션을 발급한다. */
@Service
@RequiredArgsConstructor
public class SessionIssuer {
    private final SessionRepository sessionRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 인증된 브라우저가 다른 계정으로 전환했음을 알린다. 이전 세션 자체는 폐기하지 않는다.
     * @param previousUserId 새 로그인 직전의 계정
     */
    public record AccountSwitched(UUID previousUserId) {
    }

    /**
     * 로그인 트랜잭션에서 만료된 세션을 정리하고 새 세션을 저장한다.
     * 기존 인증 주체와 다른 계정에 발급할 때만 계정 전환 이벤트를 발행한다.
     * @param account 인증이 끝난 회원
     * @return JWT와 같은 초 단위로 만료 시각을 맞춘 1시간 세션
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UserSessionVo issue(AccountEntity account) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        this.sessionRepository.deleteExpired(now);
        UUID sessionId = UUID.randomUUID();
        Instant expiresAt = now.plus(1, ChronoUnit.HOURS);
        this.sessionRepository.save(SessionEntity.builder().sessionId(sessionId).userId(account.getUserId())
                .expiresAt(expiresAt).build());
        UUID previousUserId = CurrentUser.id();
        if (previousUserId != null && !previousUserId.equals(account.getUserId())) {
            this.applicationEventPublisher.publishEvent(new AccountSwitched(previousUserId));
        }
        return UserSessionVo.from(account, sessionId, expiresAt);
    }
}
