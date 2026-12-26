package com.moon.catchup.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.document.dto.DocumentTemplateRequest;
import com.moon.catchup.domain.document.DocumentEditVo;
import com.moon.catchup.domain.document.DocumentTemplateVo;
import com.moon.catchup.domain.document.DocumentType;
import com.moon.catchup.domain.document.DocumentVo;
import com.moon.catchup.repository.document.DocumentRepository;
import com.moon.catchup.service.document.export.DocumentDownloadService;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 같은 영속성 컨텍스트에서 계정을 전환한 뒤 문서와 연결 자료의 소유권을 다시 검사한다. */
@SpringBootTest
@Transactional
public class DocumentOwnerIntegrationTest {
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private DocumentRepository documentRepository;
    @Autowired private DocumentTemplateService documentTemplateService;
    @Autowired private DocumentService documentService;
    @Autowired private DocumentDownloadService documentDownloadService;
    @MockitoBean private SourceAttachmentStorage sourceAttachmentStorage;

    /** 소유자의 ID와 올바른 revision을 알아도 다른 계정은 목록·편집·사본·이미지·출력에 접근할 수 없다. */
    @Test
    public void isolatesTemplatesDocumentsAndAssetsAfterAccountSwitch() {
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        this.jdbcTemplate.update("INSERT INTO catchup_users(user_id) VALUES (?), (?)", ownerId, otherId);
        CurrentUser.runAs(ownerId, () -> {
            DocumentTemplateRequest request = this.jsonMapper.readValue("""
                    {"title":"소유자 템플릿","documentType":"RESUME","structure":{"schemaVersion":1,
                     "pages":[{"pageId":"12345678-1234-1234-1234-123456789abc","blocks":[]}]}}
                    """, DocumentTemplateRequest.class);
            DocumentTemplateVo template = this.documentTemplateService.create(request);
            Long templateId = template.getTemplateId();
            DocumentEditVo edit = DocumentEditVo.of("소유자 문서", templateId, null, List.of());
            DocumentVo document = this.documentService.create(DocumentType.RESUME, edit, Map.of());
            Long documentId = document.getDocumentId();
            UUID assetId = UUID.randomUUID();
            String objectKey = "document-images/" + documentId + "/" + assetId;
            this.jdbcTemplate.update("""
                    INSERT INTO document_assets(asset_id, document_id, owner_id, object_key, file_name, content_type, size_bytes)
                    VALUES (?, ?, ?, ?, 'fixture.png', 'image/png', 1)
                    """, assetId, documentId, ownerId, objectKey);
            assertThat(this.documentRepository.lockOwnedTemplate(templateId).orElseThrow().getOwnerId()).isEqualTo(ownerId);
            assertThat(this.documentRepository.lockOwned(documentId).orElseThrow().getOwnerId()).isEqualTo(ownerId);

            CurrentUser.runAs(otherId, () -> {
                assertThat(this.documentTemplateService.getList(DocumentType.RESUME, 1, 10).getTotalElements()).isZero();
                assertThat(this.documentService.getList(1, 10, null).getTotalElements()).isZero();
                assertThat(this.documentRepository.lockOwnedTemplate(templateId)).isEmpty();
                assertThat(this.documentRepository.lockOwned(documentId)).isEmpty();
                assertThat(this.documentRepository.existsById(documentId)).isFalse();
                DocumentTemplateRequest update = this.jsonMapper.readValue("""
                        {"title":"타인 수정","revision":%d,"documentType":"RESUME","structure":{"schemaVersion":1,
                         "pages":[{"pageId":"12345678-1234-1234-1234-123456789abc","blocks":[]}]}}
                        """.formatted(template.getRevision()), DocumentTemplateRequest.class);
                assertMissing(() -> this.documentTemplateService.update(templateId, update), ErrorCode.TEMPLATE_NOT_FOUND);
                assertMissing(() -> this.documentTemplateService.delete(templateId, template.getRevision()),
                        ErrorCode.TEMPLATE_NOT_FOUND);
                assertMissing(() -> this.documentService.create(DocumentType.RESUME, edit, Map.of()),
                        ErrorCode.TEMPLATE_NOT_FOUND);

                DocumentEditVo detached = DocumentEditVo.of("타인 수정", null, document.getContent(), List.of());
                Long revision = document.getRevision();
                assertMissing(() -> this.documentService.get(documentId), ErrorCode.DOCUMENT_NOT_FOUND);
                assertMissing(() -> this.documentService.update(documentId, revision, detached, Map.of()),
                        ErrorCode.DOCUMENT_NOT_FOUND);
                assertMissing(() -> this.documentService.copy(documentId, revision, detached, Map.of()),
                        ErrorCode.DOCUMENT_NOT_FOUND);
                assertMissing(() -> this.documentService.getAsset(documentId, assetId), ErrorCode.DOCUMENT_NOT_FOUND);
                assertMissing(() -> this.documentService.deleteAsset(documentId, assetId), ErrorCode.DOCUMENT_NOT_FOUND);
                assertMissing(() -> this.documentDownloadService.createDownload(documentId, revision, "PDF"),
                        ErrorCode.DOCUMENT_NOT_FOUND);
                assertMissing(() -> this.documentService.delete(documentId, revision), ErrorCode.DOCUMENT_NOT_FOUND);
            });

            verify(this.sourceAttachmentStorage, never()).read(objectKey, null);
            verify(this.sourceAttachmentStorage, never()).delete(objectKey);
            assertThat(this.documentRepository.count()).isOne();
            assertThat(this.documentTemplateService.getList(null, 1, 10).getTotalElements()).isOne();
            assertThat(this.documentTemplateService.get(templateId).getRevision()).isEqualTo(template.getRevision());
            DocumentVo stored = this.documentService.get(documentId);
            assertThat(stored.getTemplateId()).isEqualTo(templateId);
            assertThat(stored.getRevision()).isEqualTo(document.getRevision());
            assertThat(this.jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM document_assets WHERE owner_id = ? AND document_id = ? AND asset_id = ?
                    """, Integer.class, ownerId, documentId, assetId)).isOne();
        });
    }

    /** 타인 자료의 존재를 드러내지 않는 오류를 검증한다.
     * @param action 다른 계정으로 실행할 요청
     * @param code 미존재 자료에 대한 오류 코드
     */
    private static void assertMissing(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                failure -> assertThat(failure.getCode()).isEqualTo(code));
    }
}
