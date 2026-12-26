package com.moon.catchup.service.auth;

import java.util.List;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.auth.AccountEntity;
import com.moon.catchup.domain.auth.SessionRevoked;
import com.moon.catchup.domain.auth.SocialAccountEntity;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.auth.AccountRepository;
import com.moon.catchup.repository.auth.SocialAccountRepository;
import com.moon.catchup.repository.auth.WithdrawalRepository;
import com.moon.catchup.storage.source.S3AttachmentSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 계정 잠금 아래에서 확인과 자료 삭제를 처리하고 커밋 뒤에만 외부 정리를 시작한다. */
@Service
@RequiredArgsConstructor
public class WithdrawalServiceImpl implements WithdrawalService {
    private final AccountRepository accountRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final WithdrawalRepository withdrawalRepository;
    private final AiConnectionCredentialRepository credentialRepository;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final WithdrawalCleanup withdrawalCleanup;
    private final S3AttachmentSettings s3AttachmentSettings;

    /** {@inheritDoc} */
    @Override
    @Transactional
    public UUID verifyPassword(UserSessionVo session, String password) {
        String hash = this.lockAccount(session).getPasswordHash();
        if (hash == null || !this.passwordEncoder.matches(password, hash)) {
            throw new ApiException(ErrorCode.WITHDRAWAL_INVALID);
        }
        return this.issue(session, null);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public UUID getLink(UserSessionVo session, SocialProvider provider) {
        if (session == null || this.lockAccount(session).getPasswordHash() != null) {
            throw new ApiException(ErrorCode.WITHDRAWAL_INVALID);
        }
        return this.socialAccountRepository.findAllByUserId(session.getUserId()).stream()
                .filter(item -> item.getProvider() == provider).map(SocialAccountEntity::getSocialAccountId)
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.WITHDRAWAL_INVALID));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public UUID verifySocial(UserSessionVo session, SocialProvider provider, UUID link, SocialProfileVo profile) {
        if (!this.getLink(session, provider).equals(link)
                || this.socialAccountRepository.findByProviderAndSubject(provider, profile.getSubject())
                .filter(item -> item.getSocialAccountId().equals(link)).isEmpty()) {
            throw new ApiException(ErrorCode.WITHDRAWAL_INVALID);
        }
        return this.issue(session, link);
    }

    /** @return 연동 변경과 탈퇴를 직렬화하기 위해 잠근 계정 */
    private AccountEntity lockAccount(UserSessionVo session) {
        return this.accountRepository.findForUpdateByUserId(session.getUserId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    }

    /** @return 이전 확인값을 대체하는 세션별 난수 */
    private UUID issue(UserSessionVo session, UUID link) {
        UUID token = UUID.randomUUID();
        if (this.withdrawalRepository.issue(session.getUserId(), session.getSessionId(), token, link) != 1) {
            throw new ApiException(ErrorCode.WITHDRAWAL_INVALID);
        }
        return token;
    }

    /** {@inheritDoc} */
    @Override
    public boolean withdraw(UserSessionVo session, UUID token, String confirmation) {
        if (!"DELETE".equals(confirmation)) throw new ApiException(ErrorCode.INVALID_REQUEST);
        UUID owner = session.getUserId();
        Integer pendingImages = this.transactionTemplate.execute(status -> {
            this.lockAccount(session);
            if (this.withdrawalRepository.consume(owner, session.getSessionId(), token) != 1) {
                throw new ApiException(ErrorCode.WITHDRAWAL_INVALID);
            }
            if (this.withdrawalRepository.busy(owner) || this.credentialRepository.isManaging(owner)) {
                throw new ApiException(ErrorCode.WITHDRAWAL_BUSY);
            }
            List<UUID> activeSessionList = this.withdrawalRepository.sessions(owner);
            this.withdrawalRepository.enqueue(owner);
            this.withdrawalRepository.deleteJobs(owner);
            this.withdrawalRepository.deleteAttempts(owner);
            this.withdrawalRepository.deleteAttachments(owner);
            int imageCount = this.withdrawalRepository.enqueueDocumentImages(owner,
                    this.s3AttachmentSettings.getBucket(), this.s3AttachmentSettings.getPrefix());
            this.withdrawalRepository.deleteDocuments(owner);
            this.withdrawalRepository.deleteDocumentTemplates(owner);
            this.withdrawalRepository.deleteSources(owner);
            this.withdrawalRepository.deleteTemplates(owner);
            this.withdrawalRepository.deleteGuids(owner);
            this.withdrawalRepository.deleteAccount(owner);
            for (UUID id : activeSessionList) {
                this.applicationEventPublisher.publishEvent(new SessionRevoked(id));
            }
            return imageCount;
        });
        return this.withdrawalCleanup.clean(owner) && Integer.valueOf(0).equals(pendingImages);
    }
}
