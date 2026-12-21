package com.moon.catchup.service.auth;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.auth.AccountEntity;
import com.moon.catchup.domain.auth.SocialAccountEntity;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.auth.AccountRepository;
import com.moon.catchup.repository.auth.SessionRepository;
import com.moon.catchup.repository.auth.SocialAccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 외부 인증 결과를 계정에 연결하고 로그인 수단을 관리한다.
 * <p>로그인과 해제의 순서를 계정 잠금으로 확정한다. 외부 인증 호출은 이 트랜잭션 전에 마친다.
 */
@Service
@RequiredArgsConstructor
public class SocialAccountServiceImpl implements SocialAccountService {
    private final AccountRepository accountRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final SessionRepository sessionRepository;
    private final SessionIssuer sessionIssuer;

    /** {@inheritDoc} */
    @Override
    @Transactional
    public UserSessionVo login(SocialProvider provider, SocialProfileVo profile) {
        SocialAccountEntity existing = this.socialAccountRepository.findByProviderAndSubject(
                provider, profile.getSubject()).orElse(null);
        if (existing != null) {
            AccountEntity owner = this.lockAccount(existing.getUserId());
            if (!this.socialAccountRepository.existsById(existing.getSocialAccountId())) {
                throw new ApiException(ErrorCode.SOCIAL_NOT_LINKED);
            }
            this.completeProfile(owner, profile);
            return this.sessionIssuer.issue(owner);
        }
        UUID userId = UUID.randomUUID();
        if (this.accountRepository.create(userId, profile.getEmail(), null, profile.getName()) == 0) {
            throw new ApiException(ErrorCode.SOCIAL_LINK_REQUIRED);
        }
        AccountEntity account = this.accountRepository.findById(userId).orElseThrow();
        account.completeProfile(profile, null);
        this.createLink(userId, provider, profile);
        return this.sessionIssuer.issue(account);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public UserSessionVo link(UserSessionVo session, SocialProvider provider, SocialProfileVo profile) {
        AccountEntity account = this.lockActiveAccount(session);
        this.createLink(account.getUserId(), provider, profile);
        this.completeProfile(account, profile);
        return UserSessionVo.from(account, session.getSessionId(), session.getExpiresAt());
    }

    /** 기존 계정에 비어 있는 정보만 보충하고 다른 회원과 같은 이메일은 복사하지 않는다. */
    private void completeProfile(AccountEntity account, SocialProfileVo profile) {
        String email = profile.getEmail();
        boolean available = account.getEmail() == null && email != null
                && this.accountRepository.findByEmail(email).isEmpty();
        account.completeProfile(profile, available ? email : null);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void unlink(UserSessionVo session, SocialProvider provider) {
        AccountEntity account = this.lockActiveAccount(session);
        List<SocialAccountEntity> linkList = this.socialAccountRepository.findAllByUserId(account.getUserId());
        SocialAccountEntity selected = linkList.stream().filter(item -> item.getProvider() == provider)
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.SOCIAL_NOT_LINKED));
        if (account.getPasswordHash() == null && linkList.size() == 1) {
            throw new ApiException(ErrorCode.SOCIAL_LAST_METHOD);
        }
        this.socialAccountRepository.delete(selected);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public Set<SocialProvider> getLinkedProviders(UUID userId) {
        return this.socialAccountRepository.findAllByUserId(userId).stream()
                .map(SocialAccountEntity::getProvider).collect(Collectors.toUnmodifiableSet());
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public boolean hasPassword(UUID userId) {
        return this.accountRepository.findById(userId).map(account -> account.getPasswordHash() != null).orElse(false);
    }

    /**
     * 계정을 잠그고 연결 작업이 시작된 세션이 아직 유효한지 확인한다.
     * @param session 현재 요청의 세션
     * @return 연결을 변경할 계정
     * @throws ApiException 로그아웃 또는 세션 만료 시
     */
    private AccountEntity lockActiveAccount(UserSessionVo session) {
        if (session == null || session.getSessionId() == null) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED);
        }
        AccountEntity account = this.lockAccount(session.getUserId());
        this.sessionRepository.findForShareBySessionIdAndUserIdAndExpiresAtAfter(
                session.getSessionId(), session.getUserId(), Instant.now())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
        return account;
    }

    /**
     * 계정별 로그인 수단 변경을 직렬화한다.
     * @param userId 계정 식별자
     * @return 잠근 계정
     * @throws ApiException 계정이 없을 때
     */
    private AccountEntity lockAccount(UUID userId) {
        return this.accountRepository.findForUpdateByUserId(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    }

    /**
     * 제공자별로 한 계정만 연결한다. 중복되면 같은 트랜잭션의 신규 가입도 취소한다.
     * @param userId 계정 식별자
     * @param provider 로그인 제공자
     * @param profile 서버가 검증한 프로필
     * @throws ApiException 계정 또는 제공자의 연결이 중복될 때
     */
    private void createLink(UUID userId, SocialProvider provider, SocialProfileVo profile) {
        if (this.socialAccountRepository.create(UUID.randomUUID(), userId, provider.name(), profile.getSubject()) == 0) {
            throw new ApiException(ErrorCode.SOCIAL_ALREADY_LINKED);
        }
    }
}
