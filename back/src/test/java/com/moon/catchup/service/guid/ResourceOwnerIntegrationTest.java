package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.source.SourceAttachmentRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import com.moon.catchup.service.export.DocumentExportInputReader;
import com.moon.catchup.service.generation.GenerationInputService;
import com.moon.catchup.service.source.SourceAttachmentService;
import com.moon.catchup.service.source.SourceService;
import com.moon.catchup.service.template.TemplateService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** PostgreSQL과 같은 영속성 컨텍스트에서 사용자 전환 전후의 자료 접근 범위를 검증한다. */
@SpringBootTest
@Transactional
public class ResourceOwnerIntegrationTest {
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private SourceService sourceService;
    @Autowired private SourceRepository sourceRepository;
    @Autowired private SourceAttachmentRepository sourceAttachmentRepository;
    @Autowired private SourceAttachmentService sourceAttachmentService;
    @Autowired private TemplateRepository templateRepository;
    @Autowired private TemplateService templateService;
    @Autowired private GuidRepository guidRepository;
    @Autowired private GuidService guidService;
    @Autowired private GuidVersionService guidVersionService;
    @Autowired private GuidGridService guidGridService;
    @Autowired private PortfolioReferenceService portfolioReferenceService;
    @Autowired private DocumentExportInputReader documentExportInputReader;
    @Autowired private GenerationInputService generationInputService;

    /** 첨부 원본과 완료된 업로드 응답을 다른 사용자의 요청 식별자로 조회하거나 제거하지 못한다. */
    @Test
    public void isolatesSourceAttachmentsAndUploadRetries() {
        UUID owner = this.createUser();
        UUID other = this.createUser();
        long legacyId = this.createSource();
        CurrentUser.runAs(owner, () -> {
            long sourceId = this.createSource();
            UUID requestId = UUID.randomUUID();
            UUID attachmentId = UUID.randomUUID();
            this.sourceAttachmentRepository.createAttempt(requestId, List.of(requestId.toString()));
            this.sourceAttachmentRepository.insert(sourceId, attachmentId, "이미지", "image/png", 1, requestId.toString());
            this.sourceAttachmentRepository.completeAttempt(requestId, sourceId);
            assertThat(this.sourceRepository.findById(legacyId)).isEmpty();
            assertThat(this.sourceRepository.findForUpdate(sourceId).orElseThrow().getOwnerId()).isEqualTo(owner);
            assertThat(this.sourceAttachmentService.list(sourceId)).hasSize(1);
            CurrentUser.runAs(other, () -> {
                this.sourceAttachmentRepository.createAttempt(requestId, List.of("second"));
                assertThat(this.sourceAttachmentRepository.lockAttempt(requestId, false)).isEmpty();
                assertThat(this.sourceRepository.findForUpdate(sourceId)).isEmpty();
                assertThat(this.sourceRepository.countByType(SourceType.OTHER_TEXT)).isZero();
                assertThat(this.sourceRepository.findByType(SourceType.OTHER_TEXT, PageRequest.of(0, 1))).isEmpty();
                assertThat(this.sourceAttachmentRepository.findForShareById(attachmentId)).isEmpty();
                assertThat(this.sourceAttachmentRepository.remove(sourceId, attachmentId)).isEmpty();
                assertThat(this.sourceAttachmentRepository.removeAll(sourceId)).isEmpty();
                this.sourceRepository.delete(sourceId);
                assertMissing(() -> this.sourceAttachmentService.list(sourceId), ErrorCode.SOURCE_NOT_FOUND);
                assertMissing(() -> this.sourceAttachmentService.deliver(sourceId, attachmentId, null),
                        ErrorCode.ATTACHMENT_NOT_FOUND);
            });
            assertThat(this.sourceAttachmentRepository.lockAttempt(requestId, false).orElseThrow().getSourceId())
                    .isEqualTo(sourceId);
            assertThat(this.sourceAttachmentRepository.findForShareById(attachmentId)).isPresent();
        });
    }

    /** 작성·이력·파일·출력·생성 경로 전체에서 다른 사용자의 가이드를 없는 대상으로 취급한다. */
    @Test
    public void isolatesTemplatesAndGuidesIncludingDerivedResources() {
        UUID owner = this.createUser();
        UUID other = this.createUser();
        CurrentUser.runAs(owner, () -> {
            long templateId = this.templateService.createParagraph(TemplateDocumentType.COVER_LETTER, "문항",
                    ParagraphTemplateStructureVo.of(List.of(ParagraphTemplatePageVo.of(1, List.of(1)))));
            GuidCreateRequest request = this.jsonMapper.readValue("""
                    {"guid_type":"COVER_LETTER","template_id":%d,"title":"자기소개서",
                     "pages":[{"page_number":1,"question":"지원 동기",
                       "paragraphs":[{"paragraph_id":1,"guidelines":""}]}]}
                    """.formatted(templateId), GuidCreateRequest.class);
            long guidId = this.guidService.create(request);
            assertThat(this.templateRepository.findById(templateId).orElseThrow().getOwnerId()).isEqualTo(owner);
            assertThat(this.guidRepository.findForShareByGuidId(guidId).orElseThrow().getOwnerId()).isEqualTo(owner);
            CurrentUser.runAs(other, () -> {
                assertThat(this.templateService.list(1, 10).getTotalElements()).isZero();
                assertThat(this.guidService.list(1, 10).getTotalElements()).isZero();
                assertThat(this.templateRepository.deleteTemplate(templateId)).isZero();
                assertThat(this.guidRepository.findForUpdateByGuidId(guidId)).isEmpty();
                assertThat(this.guidRepository.existsById(guidId)).isFalse();
                assertMissing(() -> this.guidService.create(request), ErrorCode.TEMPLATE_NOT_FOUND);
                assertMissing(() -> this.guidService.get(guidId), ErrorCode.GUID_NOT_FOUND);
                assertMissing(() -> this.guidService.delete(guidId), ErrorCode.GUID_NOT_FOUND);
                assertMissing(() -> this.guidVersionService.list(guidId, 1, 10), ErrorCode.GUID_NOT_FOUND);
                assertMissing(() -> this.guidGridService.getImage(guidId, UUID.randomUUID()), ErrorCode.GUID_NOT_FOUND);
                assertMissing(() -> this.portfolioReferenceService.getReferenceIds(guidId), ErrorCode.GUID_NOT_FOUND);
                assertMissing(() -> this.documentExportInputReader.getInput(guidId), ErrorCode.GUID_NOT_FOUND);
                assertMissing(() -> this.generationInputService.createForAll(guidId), ErrorCode.GUID_NOT_FOUND);
            });
            assertThat(this.guidRepository.count()).isOne();
            assertThat(this.templateRepository.count()).isOne();
        });
    }

    /**
     * 로그인 없이 소유자 전환에 사용할 계정을 저장한다.
     * @return 검증용 계정 식별자
     */
    private UUID createUser() {
        UUID userId = UUID.randomUUID();
        this.jdbcTemplate.update("INSERT INTO catchup_users (user_id, email, password_hash) VALUES (?, ?, ?)",
                userId, userId + "@example.com", "disabled");
        return userId;
    }

    /**
     * 현재 사용자에게 기타 소스를 등록한다.
     * @return 저장된 소스 식별자
     */
    private long createSource() {
        return this.sourceService.register("OTHER_TEXT", "기타", Map.of("content", "본문"));
    }

    /**
     * 타인 자료와 미존재 자료를 구분할 수 없는지 확인한다.
     * @param action 타인 자료를 지정한 호출
     * @param code 대상이 없을 때의 오류 코드
     */
    private static void assertMissing(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                exception -> assertThat(exception.getCode()).isEqualTo(code));
    }
}
