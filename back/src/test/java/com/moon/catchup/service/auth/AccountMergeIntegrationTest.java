package com.moon.catchup.service.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.auth.AccountMergeVo;
import com.moon.catchup.domain.auth.MergeCountsVo;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 실제 세션과 PostgreSQL에서 통합 전후의 소유권 및 원본 세션 폐기를 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "catchup.test.legacy=false")
public class AccountMergeIntegrationTest {
    @Autowired private AccountMergeService accountMergeService;
    @Autowired private AuthService authService;
    @Autowired private SocialAccountService socialAccountService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private AiConnectionCredentialRepository credentialRepository;
    private final String password = UUID.randomUUID().toString();
    private final String email = UUID.randomUUID() + "@example.test";
    private final SocialProfileVo profile = SocialProfileVo.of(UUID.randomUUID().toString(), null);
    private UserSessionVo target;
    private UserSessionVo source;

    /** 독립 회원 두 명과 각각의 세션을 준비한다. */
    @BeforeEach
    public void prepare() {
        this.authService.signup(this.email, this.password, "일반 회원");
        this.target = this.authService.login(this.email, this.password);
        this.source = this.socialAccountService.login(SocialProvider.KAKAO, this.profile);
    }

    /** 테스트 회원의 자료만 정리한다. */
    @AfterEach
    public void cleanup() {
        for (UUID owner : new UUID[]{this.target.getUserId(), this.source.getUserId()}) {
            this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE requester_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM guids WHERE owner_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM templates WHERE owner_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM upload_attempts WHERE owner_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM attachments WHERE source_id IN (SELECT source_id FROM sources WHERE owner_id = ?)", owner);
            this.jdbcTemplate.update("DELETE FROM sources WHERE owner_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM catchup_users WHERE user_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM withdrawal_cleanup WHERE user_id = ?", owner);
        }
    }

    /** 미리보기는 자료를 변경하지 않으며 진행 중인 작업과 확인 후 수량 변경을 거부한다. */
    @Test
    public void movesOwnedRowsAndInvalidatesSourceOnly() throws Exception {
        UUID owner = this.source.getUserId();
        UUID targetId = this.target.getUserId();
        for (UUID userId : new UUID[]{owner, targetId}) {
            this.jdbcTemplate.update("""
                    INSERT INTO writing_preferences(user_id, revision, instructions, templates, favorites)
                    VALUES (?, ?, '{}', '{}', '{}')
                    """, userId, userId);
        }
        Long guide = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids(owner_id, guid_type, title, status, content)
                VALUES (?, 'RESUME', 'sample', 'DRAFT', '{}') RETURNING guid_id
                """, Long.class, owner);
        this.jdbcTemplate.update("""
                INSERT INTO guid_versions(guid_id, title, content, reason, document_updated_at)
                VALUES (?, 'sample', '{}', 'INITIAL', now())
                """, guide);
        this.jdbcTemplate.update("""
                INSERT INTO generation_jobs(job_id, guid_id, guid_title, requester_id, connection_id,
                    requested_document_updated_at, input_snapshot, target_key, status, revision)
                VALUES (?, ?, 'sample', ?, ?, now(), '{}', '[1]', 'RUNNING', 1)
                """, UUID.randomUUID(), guide, owner, UUID.randomUUID());
        AccountMergeVo stale = this.preview();
        assertThat(stale.getIncoming()).isEqualTo(MergeCountsVo.of(0, 0, 1, 1));
        this.reject(stale, this.target, this.password, ErrorCode.MERGE_BUSY);
        this.jdbcTemplate.update("""
                UPDATE generation_jobs SET status = 'FAILED', failure_reason = 'GENERATION_FAILED' WHERE requester_id = ?
                """, owner);
        this.jdbcTemplate.update("""
                INSERT INTO templates(owner_id, document_type, title, structure) VALUES (?, 'RESUME', 'sample', '{}')
                """, owner);
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id, source_type, name, details)
                VALUES (?, 'OTHER_TEXT', 'sample', '{}') RETURNING source_id
                """, Long.class, owner);
        String key = UUID.randomUUID().toString();
        this.jdbcTemplate.update("""
                INSERT INTO attachments(attachment_id, source_id, original_name, content_type, size_bytes, object_key)
                VALUES (?, ?, 'sample', 'text/plain', 1, ?)
                """, UUID.randomUUID(), sourceId, key);
        this.jdbcTemplate.update("""
                INSERT INTO upload_attempts(request_id, object_keys, source_id, owner_id, completed_at) VALUES (?, ?, ?, ?, now())
                """, UUID.randomUUID(), key, sourceId, owner);
        this.reject(stale, this.target, this.password, ErrorCode.MERGE_CHANGED);
        AccountMergeVo preview = this.preview();
        assertThat(preview.getIncoming()).isEqualTo(MergeCountsVo.of(1, 1, 1, 1));
        this.accountMergeService.confirm(this.target, preview.getToken(), this.password);
        assertThat(this.jdbcTemplate.queryForList("""
                SELECT revision FROM writing_preferences WHERE user_id IN (?, ?)
                """, UUID.class, owner, targetId)).containsExactly(targetId);
        this.reject(preview, this.target, this.password, ErrorCode.MERGE_INVALID);
        assertThat(this.authService.findSession(this.source.getSessionId(), owner)).isNull();
        assertThat(this.authService.findSession(this.target.getSessionId(), targetId)).isNotNull();
        assertThat(this.socialAccountService.login(SocialProvider.KAKAO, this.profile).getUserId()).isEqualTo(targetId);
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT count(*) FROM guids g JOIN guid_versions v USING(guid_id) JOIN generation_jobs j USING(guid_id)
                WHERE g.owner_id = ? AND j.requester_id = ? AND j.event_id = 0
                """, Integer.class, targetId, targetId)).isOne();
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT count(*) FROM sources s JOIN attachments a USING(source_id) JOIN upload_attempts u USING(source_id)
                WHERE s.owner_id = ? AND u.owner_id = ? AND a.object_key = ?
                """, Integer.class, targetId, targetId, key)).isOne();
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM templates WHERE owner_id = ?",
                Integer.class, targetId)).isOne();
        assertThat(this.jdbcTemplate.queryForObject(
                "SELECT provider FROM account_merge_history WHERE user_id = ?", String.class, targetId)).isEqualTo("KAKAO");
        verify(this.credentialRepository).deleteCredentials(owner);
    }

    /** 다른 세션, 틀린 비밀번호, 취소와 인증 후 로그인 수단 변경은 통합을 확정하지 않는다. */
    @Test
    public void rejectsChangedCredentialsAndCancelledRequests() {
        AccountMergeVo preview = this.preview();
        this.reject(preview, this.authService.login(this.email, this.password), this.password, ErrorCode.MERGE_INVALID);
        this.reject(preview, this.target, "wrong-password", ErrorCode.MERGE_PASSWORD);
        this.accountMergeService.cancel(this.target);
        this.reject(preview, this.target, this.password, ErrorCode.MERGE_INVALID);
        AccountMergeVo changed = this.preview();
        this.socialAccountService.link(this.source, SocialProvider.GOOGLE, this.profile);
        this.reject(changed, this.target, this.password, ErrorCode.MERGE_UNSUPPORTED);
        assertThat(this.socialAccountService.login(SocialProvider.KAKAO, this.profile).getUserId())
                .isEqualTo(this.source.getUserId());
    }

    /** @return 인증한 카카오 연동에 대한 미리보기 */
    private AccountMergeVo preview() {
        return this.accountMergeService.preview(this.target, SocialProvider.KAKAO, this.profile);
    }

    /** 거절 사유를 검증한다. */
    private void reject(AccountMergeVo preview, UserSessionVo session, String input, ErrorCode code) {
        assertThatThrownBy(() -> this.accountMergeService.confirm(session, preview.getToken(), input))
                .isInstanceOf(ApiException.class).hasMessage(code.name());
    }
}
