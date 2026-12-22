package com.moon.catchup.service.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.template.dto.TemplateCreateRequest;
import com.moon.catchup.domain.source.ReferenceAnalysisVo;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.service.template.ReferenceTemplateService;
import com.moon.catchup.service.template.TemplateService;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 실제 커밋과 소유자 전환, 지연된 제공자 응답 사이의 순서를 검증한다. */
@SpringBootTest
public class ReferenceAnalysisIntegrationTest {
    @MockitoBean private SourceAttachmentStorage sourceAttachmentStorage;
    @Autowired private SourceAttachmentRegistrationService sourceAttachmentRegistrationService;
    @Autowired private SourceService sourceService;
    @Autowired private ReferenceTemplateService referenceTemplateService;
    @Autowired private TemplateService templateService;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private SourceManagementService sourceManagementService;
    @Autowired private ReferenceAnalysisService referenceAnalysisService;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private AiParagraphGenerationProvider provider;
    private final UUID owner = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach
    public void createOwners() {
        this.jdbcTemplate.update("INSERT INTO catchup_users(user_id) VALUES (?), (?)", this.owner, this.other);
    }

    @AfterEach
    public void deleteOwners() {
        this.jdbcTemplate.update("DELETE FROM templates WHERE owner_id = ?", this.owner);
        this.jdbcTemplate.update("DELETE FROM upload_attempts WHERE owner_id = ?", this.owner);
        this.jdbcTemplate.update("DELETE FROM attachments WHERE source_id IN (SELECT source_id FROM sources WHERE owner_id = ?)", this.owner);
        this.jdbcTemplate.update("DELETE FROM sources WHERE owner_id IN (?, ?)", this.owner, this.other);
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE user_id IN (?, ?)", this.owner, this.other);
    }

    private long create(String text) {
        return this.sourceService.register("REFERENCE", "예시", Map.of("content", text));
    }

    private ReferenceAnalysisVo result(long id, String status) {
        await().pollInSameThread().atMost(Duration.ofSeconds(6)).until(
                () -> status.equals(this.referenceAnalysisService.get(id).getStatus()));
        return this.referenceAnalysisService.get(id);
    }

    /** 범위와 편집본을 우선하고 실제 저장 구조와 재조회 사본에 분석 원문을 남기지 않는다. */
    @Test
    public void designsWithScopedEditsAndStoresOnlyLinks() {
        when(this.provider.analyzeReference(anyString(), anyList())).thenReturn(
                Map.of("layout", "자동 세로", "style", "간결한 문장"));
        when(this.provider.designTemplate(anyString(), anyMap())).thenAnswer(call -> {
            String input = call.getArgument(0);
            assertThat(input).contains("편집 가로", "간결한 문장")
                    .doesNotContain("자동 세로", "잘못된 문체", "원문 이력", "외계회사");
            return """
                    {"candidates":["RESUME"],"rules":"결론부터 작성","tone":"간결한 개조식",
                     "pages":[{"orientation":"LANDSCAPE","color":"#17365D","fontSize":12,
                     "blocks":[{"id":1,"title":"기술","x":5,"y":8,"width":185,"height":120}]}]}
                    """;
        });
        CurrentUser.runAs(this.owner, () -> {
            long automatic = this.create("원문 이력");
            long layout = this.sourceService.register("REFERENCE", "가상문 외계회사",
                    Map.of("content", "원문 이력", "referenceScopes", List.of("LAYOUT")));
            this.result(automatic, "READY");
            this.result(layout, "READY");
            this.referenceAnalysisService.update(layout, Map.of("layout", "편집 가로 771122", "style", "잘못된 문체"));
            List<Long> referenceList = List.of(automatic, layout);
            CurrentUser.runAs(this.other, () -> assertThatThrownBy(() ->
                    this.referenceTemplateService.suggest(referenceList, null, null)).isInstanceOf(ApiException.class));
            ReferenceTemplateVo proposal = this.referenceTemplateService.suggest(referenceList, null, null);
            verify(this.provider, times(1)).designTemplate(anyString(), anyMap());
            String request = """
                    {"document_type":"RESUME","title":"새 템플릿","writing_settings":{"global":%s},
                     "structure":{"pages":[{"orientation":"LANDSCAPE","design":%s,"blocks":[
                     {"id":1,"type":"TEXT","title":"기술","placement":{"row":1,"column":1,"column_span":12}}]}]}}
                    """.formatted(this.jsonMapper.writeValueAsString(proposal.getGlobal()),
                    this.jsonMapper.writeValueAsString(proposal.getPages().getFirst().getDesign()));
            long templateId = this.templateService.createGrid(TemplateDocumentType.RESUME,
                    this.jsonMapper.readValue(request, TemplateCreateRequest.class));
            String stored = this.jdbcTemplate.queryForObject("SELECT structure::text FROM templates WHERE template_id = ?",
                    String.class, templateId);
            assertThat(stored).contains("linkOnly").doesNotContain("원문 이력", "가상문", "외계회사", "771122", "analysis");
            assertThat(this.templateService.getTemplate(templateId).getWritingSettings().toString())
                    .contains("references=" + referenceList).doesNotContain("가상문", "외계회사", "771122", "analysis");
        });
    }

    @Test
    public void reusesOnlyOwnerResultsAndInvalidatesScopeAndVersion() {
        when(this.provider.analyzeReference(anyString(), anyList())).thenAnswer(call ->
                Map.of("style", CurrentUser.id().toString()));
        CurrentUser.runAs(this.owner, () -> {
            this.transactionTemplate.executeWithoutResult(transaction -> {
                create("취소");
                transaction.setRollbackOnly();
            });
            long first = create("동일");
            long second = create("동일");
            result(first, "READY");
            result(second, "READY");
            this.referenceAnalysisService.update(first, Map.of("style", "편집"));
            assertThat(result(create("동일"), "READY").getCurrent()).containsEntry("style", this.owner.toString());
            verify(this.provider, times(1)).analyzeReference(anyString(), anyList());
            CurrentUser.runAs(this.other, () -> {
                assertThatThrownBy(() -> this.referenceAnalysisService.retry(first)).isInstanceOf(ApiException.class);
                assertThat(result(create("동일"), "READY").getCurrent()).containsEntry("style", this.other.toString());
            });
            this.sourceManagementService.update(first, "REFERENCE", "예시",
                    Map.of("content", "동일", "referenceScopes", List.of("LAYOUT")), List.of());
            ReferenceAnalysisVo changed = result(first, "READY");
            assertThat(changed.getCurrent()).containsEntry("style", "편집");
            assertThat(changed.getCandidate()).containsEntry("style", this.owner.toString());
            this.jdbcTemplate.update("UPDATE sources SET analysis_version = 0, analysis_key = null WHERE source_id = ?", first);
            assertThat(result(first, "READY").getJob()).isNotEqualTo(changed.getJob());
            verify(this.provider, times(4)).analyzeReference(anyString(), anyList());
        });
    }

    @Test
    public void waitsForExplicitRetryAndKeepsEditsUntilApply() {
        when(this.provider.analyzeReference(anyString(), anyList()))
                .thenThrow(new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED))
                .thenThrow(new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT))
                .thenReturn(Map.of("style", "결과"));
        CurrentUser.runAs(this.owner, () -> {
            long id = create("미연결");
            result(id, "DISCONNECTED");
            this.referenceAnalysisService.update(id, Map.of("style", "수동"));
            this.referenceAnalysisService.retry(id);
            ReferenceAnalysisVo limited = result(id, "LIMIT");
            assertThat(limited.getCurrent()).containsEntry("style", "수동");
            verify(this.provider, times(2)).analyzeReference(anyString(), anyList());
            this.referenceAnalysisService.retry(id);
            ReferenceAnalysisVo ready = result(id, "READY");
            assertThat(ready.getCurrent()).containsEntry("style", "수동");
            assertThatThrownBy(() -> this.referenceAnalysisService.apply(id, limited.getJob()))
                    .isInstanceOf(ApiException.class);
            assertThat(this.referenceAnalysisService.apply(id, ready.getJob()).getCurrent()).isEqualTo(ready.getCandidate());
        });
    }

    @Test
    public void discardsDelayedResponsesAfterReplacement() {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(this.provider.analyzeReference(anyString(), anyList())).thenAnswer(call -> {
            String input = call.getArgument(0);
            if (input.endsWith("과거")) {
                started.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return Map.of("style", input);
        });
        CurrentUser.runAs(this.owner, () -> {
            long id = create("과거");
            try {
                await().until(() -> started.getCount() == 0);
                this.referenceAnalysisService.retry(id);
                this.sourceManagementService.update(id, "REFERENCE", "예시", Map.of("content", "최신"), List.of());
                assertThat(result(id, "READY").getCurrent().get("style")).endsWith("최신");
            } finally {
                release.countDown();
            }
            await().pollInSameThread().during(Duration.ofMillis(400)).until(() ->
                    this.referenceAnalysisService.get(id).getCurrent().get("style").endsWith("최신"));
            verify(this.provider, times(2)).analyzeReference(anyString(), anyList());
            this.sourceManagementService.delete(id);
            assertThatThrownBy(() -> this.referenceAnalysisService.get(id)).isInstanceOf(ApiException.class);
        });
    }

    /** 첨부의 파일명과 키가 바뀌어도 바이트가 같으면 재사용하고 다른 PDF는 새로 분석한다. */
    @Test
    public void sendsReducedImagesAndPdfPagesAndReusesIdenticalBytes() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(24, 24, BufferedImage.TYPE_INT_RGB), "png", png);
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            document.addPage(new PDPage());
            document.save(pdf);
        }
        MockMultipartFile image = new MockMultipartFile("files", "1.png", "image/png", png.toByteArray());
        MockMultipartFile renamed = new MockMultipartFile("files", "2.png", "image/png", png.toByteArray());
        MockMultipartFile pages = new MockMultipartFile("files", "3.pdf", "application/pdf", pdf.toByteArray());
        when(this.sourceAttachmentStorage.read(anyString(), isNull()))
                .thenReturn(image.getInputStream(), renamed.getInputStream(), pages.getInputStream());
        when(this.provider.analyzeReference(anyString(), anyList())).thenAnswer(call -> {
            List<String> imageList = call.getArgument(1);
            assertThat(imageList).allMatch(data -> data.startsWith("data:image/jpeg;base64,"));
            return Map.of("layout", Integer.toString(imageList.size()));
        });
        CurrentUser.runAs(this.owner, () -> {
            long id = this.sourceAttachmentRegistrationService.registerUpload(UUID.randomUUID(), "REFERENCE",
                    "이미지", Map.of(), List.of(image));
            assertThat(result(id, "READY").getCurrent()).containsEntry("layout", "1");
            this.sourceManagementService.updateWithFiles(id, "REFERENCE", "이름 변경", Map.of(), List.of(),
                    UUID.randomUUID(), List.of(renamed));
            result(id, "READY");
            verify(this.provider, times(1)).analyzeReference(anyString(), anyList());
            this.sourceManagementService.updateWithFiles(id, "REFERENCE", "교체", Map.of(), List.of(),
                    UUID.randomUUID(), List.of(pages));
            assertThat(result(id, "READY").getCurrent()).containsEntry("layout", "2");
            verify(this.provider, times(2)).analyzeReference(anyString(), anyList());
            this.sourceManagementService.delete(id);
        });
    }

    /** 삭제 중이던 분석은 행이나 캐시를 복원하지 않는다. */
    @Test
    public void ignoresResponseForDeletedSource() {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(this.provider.analyzeReference(anyString(), anyList())).thenAnswer(call -> {
            started.countDown();
            release.await(10, TimeUnit.SECONDS);
            return Map.of("style", "삭제 전");
        });
        CurrentUser.runAs(this.owner, () -> {
            long id = create("삭제");
            try {
                await().until(() -> started.getCount() == 0);
                this.sourceManagementService.delete(id);
            } finally {
                release.countDown();
            }
            await().during(Duration.ofMillis(400)).until(() -> this.jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM sources WHERE source_id = ?", Long.class, id) == 0);
            result(create("삭제"), "READY");
            verify(this.provider, times(2)).analyzeReference(anyString(), anyList());
        });
    }
}
