package com.moon.catchup.service.auth;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.AccountRequestGate;
import com.moon.catchup.domain.auth.AccountEntity;
import com.moon.catchup.domain.auth.AccountMergeVo;
import com.moon.catchup.domain.auth.MergeCountsVo;
import com.moon.catchup.domain.auth.SessionRevoked;
import com.moon.catchup.domain.auth.SocialAccountEntity;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.auth.AccountMergeRepository;
import com.moon.catchup.repository.auth.AccountRepository;
import com.moon.catchup.repository.auth.SessionRepository;
import com.moon.catchup.repository.auth.SocialAccountRepository;
import com.moon.catchup.repository.auth.WithdrawalRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 외부 인증과 동일 세션의 명시적 확인 사이에서만 통합을 허용한다.
 * <p>미리보기는 로컬 메모리에서 5분 후 만료되며 서버 재시작 시 폐기된다.
 * 다른 로그인 수단이 있는 원본은 추가 인증 없이 함께 넘길 수 없으므로 거절한다.
 */
@Service
@RequiredArgsConstructor
public class AccountMergeServiceImpl implements AccountMergeService {
    private final AccountRepository accountRepository;
    private final AccountMergeRepository accountMergeRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final SessionRepository sessionRepository;
    private final WithdrawalRepository withdrawalRepository;
    private final AiConnectionCredentialRepository credentialRepository;
    private final AccountRequestGate accountRequestGate;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final WithdrawalCleanup withdrawalCleanup;
    private final Map<UUID, AccountMergeVo> pending = new HashMap<>();

    /** {@inheritDoc} */
    @Override
    @Transactional
    public AccountMergeVo preview(UserSessionVo session, SocialProvider provider, SocialProfileVo profile) {
        this.cancel(session);
        SocialAccountEntity link = this.socialAccountRepository.findByProviderAndSubject(provider, profile.getSubject())
                .orElse(null);
        if (link == null) return null;
        UUID target = session.getUserId();
        UUID source = link.getUserId();
        if (target.equals(source)) throw new ApiException(ErrorCode.SOCIAL_ALREADY_LINKED);
        this.lockAndValidate(session, source, link.getSocialAccountId(), provider);
        AccountMergeVo preview = AccountMergeVo.of(session, link, this.count(target), this.count(source));
        synchronized (this.pending) {
            Instant now = Instant.now();
            this.pending.values().removeIf(item -> !item.getExpiresAt().isAfter(now));
            if (this.pending.size() >= 1024) throw new ApiException(ErrorCode.SOCIAL_BUSY);
            this.pending.put(session.getSessionId(), preview);
        }
        return preview;
    }

    /** {@inheritDoc} */
    @Override
    public void cancel(UserSessionVo session) {
        synchronized (this.pending) {
            this.pending.remove(session.getSessionId());
        }
    }

    /** {@inheritDoc} */
    @Override
    public void confirm(UserSessionVo session, UUID token, String password) {
        AccountMergeVo preview;
        synchronized (this.pending) {
            preview = this.pending.get(session.getSessionId());
            if (preview == null || !preview.getToken().equals(token) || !preview.getTarget().equals(session.getUserId())
                    || !preview.getExpiresAt().isAfter(Instant.now())) {
                throw new ApiException(ErrorCode.MERGE_INVALID);
            }
        }
        UUID source = preview.getSource();
        if (!this.accountRequestGate.enter(source, true)) throw new ApiException(ErrorCode.MERGE_BUSY);
        try {
            this.transactionTemplate.executeWithoutResult(status -> this.transfer(session, preview, password));
        } finally {
            this.accountRequestGate.leave(source);
        }
        this.withdrawalCleanup.clean(source);
    }

    /** DB 잠금 아래 세션·수량을 다시 확인하고 자료 이전 후에만 원본 계정을 제거한다. */
    private void transfer(UserSessionVo session, AccountMergeVo preview, String password) {
        UUID source = preview.getSource();
        UUID target = session.getUserId();
        AccountEntity owner = this.lockAndValidate(session, source, preview.getLink(), preview.getProvider());
        if (!this.passwordEncoder.matches(password, owner.getPasswordHash())) {
            throw new ApiException(ErrorCode.MERGE_PASSWORD);
        }
        if (this.withdrawalRepository.busy(source) || this.withdrawalRepository.busy(target)
                || this.credentialRepository.isManaging(source) || this.credentialRepository.isManaging(target)) {
            throw new ApiException(ErrorCode.MERGE_BUSY);
        }
        if (!preview.getCurrent().equals(this.count(target)) || !preview.getIncoming().equals(this.count(source))) {
            throw new ApiException(ErrorCode.MERGE_CHANGED);
        }
        synchronized (this.pending) {
            if (!preview.getExpiresAt().isAfter(Instant.now()) || !this.pending.remove(session.getSessionId(), preview)) {
                throw new ApiException(ErrorCode.MERGE_INVALID);
            }
        }
        MergeCountsVo moved = MergeCountsVo.of(this.accountMergeRepository.moveSources(source, target),
                this.accountMergeRepository.moveTemplates(source, target),
                this.accountMergeRepository.moveGuides(source, target),
                this.accountMergeRepository.moveJobs(source, target));
        if (!preview.getIncoming().equals(moved)
                || this.accountMergeRepository.moveLink(source, target, preview.getLink()) != 1) {
            throw new ApiException(ErrorCode.MERGE_CHANGED);
        }
        this.accountMergeRepository.moveUploads(source, target);
        List<UUID> sessionList = this.withdrawalRepository.sessions(source);
        this.accountMergeRepository.recordMerge(target, preview.getProvider().name());
        this.accountMergeRepository.enqueueCredentials(source);
        this.withdrawalRepository.deleteAccount(source);
        for (UUID id : sessionList) this.applicationEventPublisher.publishEvent(new SessionRevoked(id));
    }

    /** UUID 순으로 두 계정을 잠그고 동일 연동이 여전히 단독 로그인 수단인지 확인한다. */
    private AccountEntity lockAndValidate(UserSessionVo session, UUID source, UUID link, SocialProvider provider) {
        UUID target = session.getUserId();
        boolean targetFirst = target.compareTo(source) < 0;
        AccountEntity first = this.lock(targetFirst ? target : source);
        AccountEntity second = this.lock(targetFirst ? source : target);
        AccountEntity owner = targetFirst ? first : second;
        AccountEntity incoming = targetFirst ? second : first;
        this.sessionRepository.findForShareBySessionIdAndUserIdAndExpiresAtAfter(session.getSessionId(), target, Instant.now())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
        List<SocialAccountEntity> linkList = this.socialAccountRepository.findAllByUserId(source);
        if (owner.getPasswordHash() == null || incoming.getPasswordHash() != null || linkList.size() != 1) {
            throw new ApiException(ErrorCode.MERGE_UNSUPPORTED);
        }
        if (!linkList.getFirst().getSocialAccountId().equals(link) || linkList.getFirst().getProvider() != provider) {
            throw new ApiException(ErrorCode.MERGE_INVALID);
        }
        if (this.socialAccountRepository.findAllByUserId(target).stream().anyMatch(item -> item.getProvider() == provider)) {
            throw new ApiException(ErrorCode.SOCIAL_ALREADY_LINKED);
        }
        return owner;
    }

    /** @return 통합 중 연동 변경과 탈퇴를 차단한 회원 */
    private AccountEntity lock(UUID id) {
        return this.accountRepository.findForUpdateByUserId(id).orElseThrow(() -> new ApiException(ErrorCode.MERGE_INVALID));
    }

    /** @return 한 계정의 자료 수 */
    private MergeCountsVo count(UUID owner) {
        AccountMergeRepository.Counts counts = this.accountMergeRepository.countResources(owner);
        return MergeCountsVo.of(counts.getSources(), counts.getTemplates(), counts.getGuides(), counts.getJobs());
    }
}
