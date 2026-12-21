package com.moon.catchup.service.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.source.SourceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 실제 PostgreSQL 제약과 잠금을 사용해 인증 수단 변경과 소유권을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "catchup.test.legacy=false")
public class SocialAccountIntegrationTest {
    @Autowired private AuthService authService;
    @Autowired private SocialAccountService socialAccountService;
    @Autowired private SourceRepository sourceRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    private final String email = UUID.randomUUID() + "@example.org";
    private final String password = UUID.randomUUID().toString();
    private final SocialProfileVo profile = SocialProfileVo.of(UUID.randomUUID().toString(), this.email);

    /** 연결한 계정의 기존 소스와 비밀번호를 유지하고 해제 후 일반 로그인을 허용한다. */
    @Test
    @Transactional
    public void retainsAccountAndSourcesAfterExplicitLink() {
        this.authService.signup(this.email, this.password, "기존 이름");
        UserSessionVo original = this.authService.login(this.email, this.password);
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(source_type, name, details, owner_id)
                VALUES ('WRITING_STYLE', '등록 예제', '{}', ?) RETURNING source_id
                """, Long.class, original.getUserId());
        this.socialAccountService.link(original, SocialProvider.GOOGLE, this.profile);
        UserSessionVo linked = this.socialAccountService.login(SocialProvider.GOOGLE,
                SocialProfileVo.of(this.profile.getSubject(), null));
        assertThat(linked.getUserId()).isEqualTo(original.getUserId());
        assertThat(linked.getName()).isEqualTo("기존 이름");
        assertThat(linked.getEmail()).isEqualTo(this.email);
        assertThat(linked.getSessionId()).isNotEqualTo(original.getSessionId());
        assertThat(linked.getExpiresAt()).isBetween(Instant.now().plusSeconds(3500), Instant.now().plusSeconds(3601));
        CurrentUser.runAs(linked.getUserId(), () -> assertThat(this.sourceRepository.findById(sourceId)).isPresent());
        assertThat(this.socialAccountService.hasPassword(linked.getUserId())).isTrue();
        this.socialAccountService.unlink(linked, SocialProvider.GOOGLE);
        assertThat(this.socialAccountService.getLinkedProviders(linked.getUserId())).isEmpty();
        assertThat(this.authService.login(this.email, this.password).getUserId()).isEqualTo(original.getUserId());
    }

    /** 같은 이메일의 일반 계정에 소셜 로그인을 자동으로 연결하지 않는다. */
    @Test
    @Transactional
    public void rejectsImplicitLinkByEmail() {
        UserSessionVo account = this.authService.signup(this.email, this.password, "기존 이름");
        SocialProfileVo matching = SocialProfileVo.of(this.profile.getSubject(), this.email.toUpperCase(Locale.ROOT));
        assertThatThrownBy(() -> this.socialAccountService.login(SocialProvider.GOOGLE, matching))
                .isInstanceOf(ApiException.class).hasMessage(ErrorCode.SOCIAL_LINK_REQUIRED.name());
        assertThat(this.socialAccountService.getLinkedProviders(account.getUserId())).isEmpty();
    }

    /** 제공자 식별자가 같아도 제공자가 다르면 독립된 계정이며 비밀번호 없는 계정은 일반 로그인을 차단한다. */
    @Test
    @Transactional
    public void separatesProvidersAndRejectsDuplicateLinks() {
        UserSessionVo kakao = this.socialAccountService.login(SocialProvider.KAKAO, this.profile);
        UserSessionVo naver = this.socialAccountService.login(SocialProvider.NAVER,
                SocialProfileVo.of(this.profile.getSubject(), null));
        assertThat(kakao.getUserId()).isNotEqualTo(naver.getUserId());
        assertThat(this.authService.findSession(kakao.getSessionId(), kakao.getUserId()).getEmail()).isEqualTo(this.email);
        assertThatThrownBy(() -> this.authService.login(this.email, this.password))
                .isInstanceOf(ApiException.class).hasMessage(ErrorCode.INVALID_CREDENTIALS.name());
        assertThat(this.socialAccountService.hasPassword(kakao.getUserId())).isFalse();
        assertThatThrownBy(() -> this.socialAccountService.link(naver, SocialProvider.KAKAO, this.profile))
                .isInstanceOf(ApiException.class).hasMessage(ErrorCode.SOCIAL_ALREADY_LINKED.name());
        assertThatThrownBy(() -> this.socialAccountService.link(kakao, SocialProvider.KAKAO,
                SocialProfileVo.of(UUID.randomUUID().toString(), null)))
                .isInstanceOf(ApiException.class).hasMessage(ErrorCode.SOCIAL_ALREADY_LINKED.name());
        assertThat(this.socialAccountService.getLinkedProviders(naver.getUserId())).containsExactly(SocialProvider.NAVER);
    }

    /** 기존 소셜 계정의 빈 정보는 다음 로그인 때 보충하되 다른 계정의 이메일은 가져오지 않는다. */
    @Test
    @Transactional
    public void fillsMissingProfileWithoutMergingAccounts() {
        this.authService.signup(this.email, this.password, null);
        String subject = this.profile.getSubject();
        UserSessionVo initial = this.socialAccountService.login(SocialProvider.KAKAO, SocialProfileVo.of(subject, null));
        String image = "https://k.kakaocdn.net/profile.jpg";
        UserSessionVo updated = this.socialAccountService.login(SocialProvider.KAKAO,
                SocialProfileVo.of(subject, this.email, "달", image));
        assertThat(updated.getUserId()).isEqualTo(initial.getUserId());
        assertThat(updated.getEmail()).isNull();
        assertThat(updated.getName()).isEqualTo("달");
        assertThat(this.authService.findSession(initial.getSessionId(), initial.getUserId()).getProfileImageUrl())
                .isEqualTo(image);
        assertThat(SocialProfileVo.of(subject, null, null, "https://example.org/image").getProfileImageUrl()).isNull();
    }

    /** 로그인 중 폐기된 세션으로는 연결을 변경할 수 없다. */
    @Test
    @Transactional
    public void rejectsRevokedSession() {
        UserSessionVo kakao = this.socialAccountService.login(SocialProvider.KAKAO, this.profile);
        this.authService.logout(kakao);
        assertThatThrownBy(() -> this.socialAccountService.link(kakao, SocialProvider.NAVER, this.profile))
                .isInstanceOf(ApiException.class).hasMessage(ErrorCode.UNAUTHENTICATED.name());
    }

    /**
     * 두 개의 로그인 수단을 동시에 제거해도 하나만 해제할 수 있다.
     * @throws Exception 동시 실행 실패 또는 대기 시간 초과
     */
    @Test
    public void preservesOneMethodDuringConcurrentUnlinks() throws Exception {
        UserSessionVo session = this.socialAccountService.login(SocialProvider.KAKAO, this.profile);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            this.socialAccountService.link(session, SocialProvider.NAVER, this.profile);
            CyclicBarrier barrier = new CyclicBarrier(2);
            Future<Boolean> kakao = executor.submit(() -> this.unlinkAfterBarrier(session, SocialProvider.KAKAO, barrier));
            Future<Boolean> naver = executor.submit(() -> this.unlinkAfterBarrier(session, SocialProvider.NAVER, barrier));
            assertThat(kakao.get(10, TimeUnit.SECONDS)).isNotEqualTo(naver.get(10, TimeUnit.SECONDS));
            assertThat(this.socialAccountService.getLinkedProviders(session.getUserId())).hasSize(1);
        } finally {
            this.jdbcTemplate.update("DELETE FROM catchup_users WHERE user_id = ?", session.getUserId());
        }
    }

    /**
     * 두 요청이 모두 준비되면 해제를 시작한다.
     * @param session 변경할 세션
     * @param provider 삭제할 제공자
     * @param barrier 요청 동기화 지점
     * @return 정상 해제 여부
     * @throws Exception 동기화 실패
     */
    private boolean unlinkAfterBarrier(UserSessionVo session, SocialProvider provider, CyclicBarrier barrier)
            throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            this.socialAccountService.unlink(session, provider);
            return true;
        } catch (ApiException exception) {
            assertThat(exception.getCode()).isEqualTo(ErrorCode.SOCIAL_LAST_METHOD);
            return false;
        }
    }
}
