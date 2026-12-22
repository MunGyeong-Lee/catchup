package com.moon.catchup.service.preference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.guid.dto.DocumentDraftRequest;
import com.moon.catchup.controller.preference.dto.WritingPreferenceRequest;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.preference.WritingPreferenceVo;
import com.moon.catchup.service.generation.GenerationInputService;
import com.moon.catchup.service.guid.DocumentCopyService;
import com.moon.catchup.service.guid.GuidService;
import com.moon.catchup.service.guid.GuidVersionService;
import com.moon.catchup.service.guid.WritingPlanService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** PostgreSQL에서 계정과 문서 사본 사이의 격리 및 버전 경합을 검증한다. */
@SpringBootTest
@Transactional
public class WritingPreferenceIntegrationTest {
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private EntityManager entityManager;
    @Autowired private WritingPreferenceService writingPreferenceService;
    @Autowired private WritingPlanService writingPlanService;
    @Autowired private GuidService guidService;
    @Autowired private GuidVersionService guidVersionService;
    @Autowired private DocumentCopyService documentCopyService;
    @Autowired private GenerationInputService generationInputService;

    /** 계정 설정 변경 전후의 생성 입력을 비교하고 최초 버전 복원과 복제도 확인한다. */
    @Test
    public void preservesIndependentDocumentSnapshots() {
        UUID owner = this.createAccount();
        UUID other = this.createAccount();
        CurrentUser.runAs(owner, () -> {
            WritingPreferenceVo saved = this.update(owner, "첫 문체");
            DocumentDraftRequest draft = this.jsonMapper.readValue("""
                    {"guid_type":"RESUME","manual":true,"writing_settings":{"global":{"design":""}}}
                    """, DocumentDraftRequest.class);
            long id = this.writingPlanService.createDraft(draft);
            this.reload();
            long version = this.guidVersionService.list(id, 1, 10).getContent().getFirst().getVersionId();
            Map<String, Object> before = this.input(id);
            assertThat(before).containsEntry("tone", "첫 문체").containsEntry("design", "")
                    .containsEntry("exclusions", "금지어");
            this.update(saved.getRevision(), "새 문체");
            this.reload();
            CurrentUser.runAs(other, () -> assertThat(this.writingPreferenceService.get(null).getPersonal()).isEmpty());
            assertThat(this.input(id)).isEqualTo(before);
            long copy = this.documentCopyService.create(id, this.guidService.get(id).getUpdatedAt());
            this.guidService.updateBody(id, GuidBodyVo.of(1, 1, "수정"));
            this.reload();
            this.guidVersionService.restore(id, version, this.guidService.get(id).getUpdatedAt());
            this.reload();
            assertThat(this.input(id)).isEqualTo(before);
            assertThat(this.input(copy)).isEqualTo(before);
            assertThat(this.input(this.writingPlanService.createDraft(draft))).containsEntry("tone", "새 문체");
        });
    }

    /** 오래된 설정으로 다른 요청이 저장한 값을 덮어쓸 수 없다. */
    @Test
    public void rejectsStaleRevision() {
        UUID owner = this.createAccount();
        CurrentUser.runAs(owner, () -> {
            this.update(owner, "현재");
            assertThatThrownBy(() -> this.update(owner, "이전")).isInstanceOfSatisfying(ApiException.class,
                    error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PREFERENCES_CHANGED));
        });
    }

    /** 계정 삭제는 개인 지침도 삭제한다. */
    @Test
    public void deletesPreferencesOnWithdrawal() {
        UUID owner = this.createAccount();
        CurrentUser.runAs(owner, () -> this.update(owner, "개인"));
        this.reload();
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE user_id = ?", owner);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM writing_preferences WHERE user_id = ?",
                Integer.class, owner)).isZero();
    }

    /** DB에 저장된 사본을 다시 읽도록 한다. */
    private void reload() {
        this.entityManager.flush();
        this.entityManager.clear();
    }

    /** 생성 대상의 지침을 읽는다.
     * @param id 문서 ID
     * @return 첫 블록의 적용 결과
     */
    private Map<String, Object> input(long id) {
        return this.generationInputService.createForAll(id).getTargetList().getFirst().getPreferences();
    }

    /** 문체와 지침을 교체한다.
     * @param revision 기준 버전
     * @param tone 변경할 문체
     * @return 저장한 설정
     */
    private WritingPreferenceVo update(UUID revision, String tone) {
        return this.writingPreferenceService.update(this.jsonMapper.readValue("""
                {"revision":"%s","tone":"%s","design":"남색","exclusions":"금지어"}
                """.formatted(revision, tone), WritingPreferenceRequest.class));
    }

    /** 임시 계정을 만든다.
     * @return 계정 ID
     */
    private UUID createAccount() {
        UUID id = UUID.randomUUID();
        this.jdbcTemplate.update("INSERT INTO catchup_users(user_id, email) VALUES (?, ?)", id, id + "@example.test");
        return id;
    }
}
