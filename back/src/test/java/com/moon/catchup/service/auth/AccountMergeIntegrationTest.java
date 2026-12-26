package com.moon.catchup.service.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.auth.AccountMergeVo;
import com.moon.catchup.domain.auth.MergeCountsVo;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.service.document.DocumentImageCleanup;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 실제 세션과 PostgreSQL에서 통합 전후의 소유권 및 원본 세션 폐기를 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"catchup.test.legacy=false", "catchup.documents.enabled=true"})
public class AccountMergeIntegrationTest {
    @Autowired private AccountMergeService accountMergeService;
    @Autowired private WithdrawalService withdrawalService;
    @Autowired private WithdrawalCleanup withdrawalCleanup;
    @Autowired private DocumentImageCleanup documentImageCleanup;
    @MockitoBean private SourceAttachmentStorage sourceAttachmentStorage;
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
            this.jdbcTemplate.update("DELETE FROM documents WHERE owner_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM templates_v2 WHERE owner_id = ?", owner);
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

    /** 연결된 자료가 추가되면 재확인을 요구하고 병합 후에도 두 계정의 이미지와 연결을 유지한다. */
    @Test
    public void movesDocumentGraphAndKeepsTargetAssets() {
        UUID owner = this.source.getUserId();
        UUID targetId = this.target.getUserId();
        String existingKey = this.createDocumentGraph(targetId);
        AccountMergeVo stale = this.preview();
        String incomingKey = this.createDocumentGraph(owner);
        this.reject(stale, this.target, this.password, ErrorCode.MERGE_CHANGED);
        this.assertDocumentGraph(owner, incomingKey);
        AccountMergeVo preview = this.preview();
        assertThat(preview.getIncoming()).isEqualTo(MergeCountsVo.of(1, 1, 1, 0));
        this.accountMergeService.confirm(this.target, preview.getToken(), this.password);
        this.assertDocumentGraph(targetId, existingKey);
        this.assertDocumentGraph(targetId, incomingKey);
        assertThat(this.pendingImageCount(incomingKey)).isZero();
        verify(this.sourceAttachmentStorage, never()).delete(incomingKey);
    }

    /** 타인 자료를 유지하고 탈퇴한 계정의 이미지 삭제 실패만 재시도한다. */
    @Test
    public void withdrawsOnlyOwnedDocumentsAndRetriesImageDeletion() {
        UUID owner = this.target.getUserId();
        String key = this.createDocumentGraph(owner);
        String otherKey = this.createDocumentGraph(this.source.getUserId());
        UUID token = this.withdrawalService.verifyPassword(this.target, this.password);
        doThrow(new IllegalStateException("storage unavailable")).doNothing().when(this.sourceAttachmentStorage).delete(key);
        assertThat(this.withdrawalService.withdraw(this.target, token, "DELETE")).isFalse();
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT (SELECT count(*) FROM documents WHERE owner_id = ?)
                     + (SELECT count(*) FROM templates_v2 WHERE owner_id = ?)
                     + (SELECT count(*) FROM document_assets WHERE owner_id = ?)
                     + (SELECT count(*) FROM document_sources WHERE owner_id = ?)
                     + (SELECT count(*) FROM catchup_users WHERE user_id = ?)
                """, Integer.class, owner, owner, owner, owner, owner)).isZero();
        this.documentImageCleanup.retry(key);
        assertThat(this.pendingImageCount(key)).isOne();
        this.documentImageCleanup.retry(key);
        assertThat(this.pendingImageCount(key)).isZero();
        this.assertDocumentGraph(this.source.getUserId(), otherKey);
        assertThat(this.pendingImageCount(otherKey)).isZero();
        verify(this.sourceAttachmentStorage, never()).delete(otherKey);
    }

    /** 공유 첨부, 문서·자산 불일치 및 알 수 없는 키는 메타데이터만 삭제한다. */
    @Test
    public void preservesSharedAndUnverifiedImageKeysOnWithdrawal() {
        UUID owner = this.target.getUserId();
        String originalKey = this.createDocumentGraph(owner);
        Long documentId = this.jdbcTemplate.queryForObject(
                "SELECT document_id FROM document_assets WHERE object_key = ?", Long.class, originalKey);
        Long otherSourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id,source_type,name,details)
                VALUES (?, 'OTHER_TEXT', 'shared', '{}') RETURNING source_id
                """, Long.class, this.source.getUserId());
        String sharedKey = UUID.randomUUID().toString();
        for (String key : List.of(sharedKey, originalKey)) {
            this.jdbcTemplate.update("""
                    INSERT INTO attachments(attachment_id,source_id,original_name,content_type,size_bytes,object_key)
                    VALUES (?,?,'shared.png','image/png',1,?)
                    """, UUID.randomUUID(), otherSourceId, key);
        }
        UUID wrongDocumentAsset = UUID.randomUUID();
        String wrongDocumentKey = "document-images/" + (documentId + 1) + "/" + wrongDocumentAsset;
        String wrongAssetKey = "document-images/" + documentId + "/" + UUID.randomUUID();
        List<String> unverifiedKeyList = List.of(sharedKey, wrongDocumentKey, wrongAssetKey, "unknown/" + UUID.randomUUID());
        for (String key : unverifiedKeyList) {
            UUID assetId = key.equals(wrongDocumentKey) ? wrongDocumentAsset : UUID.randomUUID();
            this.jdbcTemplate.update("""
                    INSERT INTO document_assets(asset_id,document_id,owner_id,object_key,file_name,content_type,size_bytes)
                    VALUES (?,?,?,?,'legacy.png','image/png',1)
                    """, assetId, documentId, owner, key);
        }
        UUID token = this.withdrawalService.verifyPassword(this.target, this.password);
        assertThat(this.withdrawalService.withdraw(this.target, token, "DELETE")).isTrue();
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM document_assets WHERE document_id = ?",
                Integer.class, documentId)).isZero();
        assertThat(this.jdbcTemplate.queryForList("SELECT object_key FROM attachments WHERE source_id = ?",
                String.class, otherSourceId)).containsExactlyInAnyOrder(sharedKey, originalKey);
        assertThat(this.pendingImageCount(originalKey)).isZero();
        verify(this.sourceAttachmentStorage, never()).delete(originalKey);
        for (String key : unverifiedKeyList) {
            assertThat(this.pendingImageCount(key)).isZero();
            verify(this.sourceAttachmentStorage, never()).delete(key);
        }
    }

    /** 이미 탈퇴 정리에 예약된 키도 실행 시점에 문서가 사용하면 삭제하지 않는다. */
    @Test
    public void checksPreviouslyQueuedWithdrawalAgainstLiveDocument() {
        UUID owner = this.target.getUserId();
        String imageKey = this.createDocumentGraph(this.source.getUserId());
        this.jdbcTemplate.update("INSERT INTO withdrawal_cleanup(user_id,target) VALUES (?,?)", owner, imageKey);
        assertThat(this.withdrawalCleanup.clean(owner)).isTrue();
        verify(this.sourceAttachmentStorage, never()).delete(imageKey);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM withdrawal_cleanup WHERE user_id = ?",
                Integer.class, owner)).isZero();
    }

    /** 첨부 소유자가 먼저 탈퇴해도 타인 문서의 전용 키와 여러 줄 예약 속 UUID 원본을 보존한다. */
    @Test
    public void preservesOtherOwnersDocumentWhenAttachmentOwnerWithdrawsFirst() {
        UUID owner = this.target.getUserId();
        UUID otherOwner = this.source.getUserId();
        String imageKey = this.createDocumentGraph(otherOwner);
        String sharedKey = UUID.randomUUID().toString();
        this.jdbcTemplate.update("""
                INSERT INTO document_assets(asset_id,document_id,owner_id,object_key,file_name,content_type,size_bytes)
                SELECT ?,document_id,owner_id,?,'shared.png','image/png',1 FROM document_assets WHERE object_key = ?
                """, UUID.randomUUID(), sharedKey, imageKey);
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id,source_type,name,details)
                VALUES (?, 'OTHER_TEXT', 'shared', '{}') RETURNING source_id
                """, Long.class, owner);
        this.jdbcTemplate.update("""
                INSERT INTO attachments(attachment_id,source_id,original_name,content_type,size_bytes,object_key)
                VALUES (?,?,'shared.png','image/png',1,?)
                """, UUID.randomUUID(), sourceId, imageKey);
        String orphan = UUID.randomUUID().toString();
        this.jdbcTemplate.update("""
                INSERT INTO upload_attempts(request_id,object_keys,owner_id,completed_at) VALUES (?,?,?,now())
                """, UUID.randomUUID(), orphan + "\n" + sharedKey, owner);
        UUID token = this.withdrawalService.verifyPassword(this.target, this.password);
        assertThat(this.withdrawalService.withdraw(this.target, token, "DELETE")).isTrue();
        verify(this.sourceAttachmentStorage).delete(orphan);
        verify(this.sourceAttachmentStorage, never()).delete(sharedKey);
        verify(this.sourceAttachmentStorage, never()).delete(imageKey);
        assertThat(this.jdbcTemplate.queryForList("SELECT object_key FROM document_assets WHERE owner_id = ?",
                String.class, otherOwner)).containsExactlyInAnyOrder(imageKey, sharedKey);
    }

    /** 첨부 없이 타인의 여러 줄 업로드 예약에만 포함된 문서 이미지 키는 탈퇴해도 삭제하지 않는다. */
    @Test
    public void preservesImageReferencedOnlyByAnotherAccountsMultilineReservationOnWithdrawal() {
        String imageKey = this.createDocumentGraph(this.target.getUserId());
        UUID requestId = UUID.randomUUID();
        UUID otherOwner = this.source.getUserId();
        String reservedKeys = UUID.randomUUID() + "\n" + imageKey + "\n" + UUID.randomUUID();
        this.jdbcTemplate.update("INSERT INTO upload_attempts(request_id, object_keys, owner_id) VALUES (?, ?, ?)",
                requestId, reservedKeys, otherOwner);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM attachments WHERE object_key = ?",
                Integer.class, imageKey)).isZero();

        UUID token = this.withdrawalService.verifyPassword(this.target, this.password);
        assertThat(this.withdrawalService.withdraw(this.target, token, "DELETE")).isTrue();

        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM document_assets WHERE object_key = ?",
                Integer.class, imageKey)).isZero();
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT object_keys FROM upload_attempts WHERE request_id = ? AND owner_id = ? AND completed_at IS NULL
                """, String.class, requestId, otherOwner)).isEqualTo(reservedKeys);
        assertThat(this.pendingImageCount(imageKey)).isZero();
        verify(this.sourceAttachmentStorage, never()).delete(imageKey);
    }

    /** 템플릿과 GUIDE에 연결된 이미지 문서를 만든다.
     * @param owner 계정 식별자
     * @return 원본 이미지 키
     */
    private String createDocumentGraph(UUID owner) {
        Long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates_v2(owner_id,title,document_type,content)
                VALUES (?, 'template', 'RESUME', '{"schemaVersion":1,"pages":[]}') RETURNING template_id
                """, Long.class, owner);
        Long documentId = this.jdbcTemplate.queryForObject("""
                INSERT INTO documents(owner_id,title,document_type,template_id,content)
                VALUES (?, 'document', 'RESUME', ?, '{"schemaVersion":1,"pages":[]}') RETURNING document_id
                """, Long.class, owner, templateId);
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id,source_type,name,details) VALUES (?, 'GUIDE', 'guide', '{}') RETURNING source_id
                """, Long.class, owner);
        this.jdbcTemplate.update("""
                INSERT INTO document_sources(document_id,source_id,owner_id,source_type,sort_order) VALUES (?,?,?,'GUIDE',0)
                """, documentId, sourceId, owner);
        UUID assetId = UUID.randomUUID();
        String key = "document-images/" + documentId + "/" + assetId;
        this.jdbcTemplate.update("""
                INSERT INTO document_assets(asset_id,document_id,owner_id,object_key,file_name,content_type,size_bytes)
                VALUES (?,?,?,?,'test.png','image/png',1)
                """, assetId, documentId, owner, key);
        return key;
    }

    /** @param key 이미지 키
     * @return 미완료 예약 수
     */
    private int pendingImageCount(String key) {
        return this.jdbcTemplate.queryForObject("SELECT count(*) FROM document_image_cleanup WHERE object_key = ?",
                Integer.class, key);
    }

    /** @param owner 예상 소유자
     * @param key 저장 경로가 유지된 이미지 키
     */
    private void assertDocumentGraph(UUID owner, String key) {
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT count(*) FROM documents JOIN templates_v2 USING(template_id,owner_id)
                JOIN document_assets USING(document_id,owner_id)
                JOIN document_sources USING(document_id,owner_id)
                JOIN sources USING(source_id,owner_id,source_type)
                WHERE owner_id = ? AND object_key = ? AND sort_order = 0
                """, Integer.class, owner, key)).isOne();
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
