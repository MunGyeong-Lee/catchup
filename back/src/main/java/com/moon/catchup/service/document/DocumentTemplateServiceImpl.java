package com.moon.catchup.service.document;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.document.dto.DocumentTemplateRequest;
import com.moon.catchup.domain.document.DocumentTemplateEntity;
import com.moon.catchup.domain.document.DocumentTemplateVo;
import com.moon.catchup.domain.document.DocumentType;
import com.moon.catchup.domain.document.TemplateStructureVo;
import com.moon.catchup.repository.document.DocumentTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 소유권과 요청 버전을 확인하고 DB 반영 시점의 동시 변경은 JPA 버전으로 검사한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DocumentTemplateServiceImpl implements DocumentTemplateService {
    private final DocumentTemplateRepository documentTemplateRepository;

    @Override
    public Page<DocumentTemplateVo> getList(DocumentType documentType, int pageNumber, int pageSize) {
        if (pageNumber < 1 || pageSize < 1 || pageSize > 100 || documentType == DocumentType.COVER_LETTER) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        UUID ownerId = CurrentUser.id();
        PageRequest page = PageRequest.of(pageNumber - 1, pageSize, Sort.by(Sort.Direction.DESC, "updatedAt", "id"));
        Page<DocumentTemplateEntity> templates = documentType == null
                ? this.documentTemplateRepository.findByOwnerId(ownerId, page)
                : this.documentTemplateRepository.findByOwnerIdAndDocumentType(ownerId, documentType, page);
        return templates.map(DocumentTemplateVo::from);
    }

    @Override
    public DocumentTemplateVo get(Long templateId) {
        return DocumentTemplateVo.from(this.getOwned(templateId));
    }

    @Override
    @Transactional
    public DocumentTemplateVo create(DocumentTemplateRequest req) {
        if (req.getDocumentType() == DocumentType.COVER_LETTER || req.getRevision() != null) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        TemplateStructureVo structure = TemplateStructureVo.of(req.getStructure(), false);
        DocumentTemplateEntity template = DocumentTemplateEntity.builder().title(req.getTitle().strip())
                .documentType(req.getDocumentType()).content(structure.getContent()).build();
        return DocumentTemplateVo.from(this.documentTemplateRepository.saveAndFlush(template));
    }

    @Override
    @Transactional
    public DocumentTemplateVo update(Long templateId, DocumentTemplateRequest req) {
        DocumentTemplateEntity template = this.getOwned(templateId);
        this.checkType(template, req.getDocumentType());
        this.checkRevision(template, req.getRevision());
        TemplateStructureVo structure = TemplateStructureVo.of(req.getStructure(), false);
        template.update(req.getTitle().strip(), structure.getContent());
        this.documentTemplateRepository.flush();
        return DocumentTemplateVo.from(template);
    }

    @Override
    @Transactional
    public void delete(Long templateId, Long revision) {
        DocumentTemplateEntity template = this.getOwned(templateId);
        this.checkRevision(template, revision);
        this.documentTemplateRepository.delete(template);
    }

    @Override
    public Map<String, Object> copyStructure(Long templateId, DocumentType documentType) {
        DocumentTemplateEntity template = this.getOwned(templateId);
        this.checkType(template, documentType);
        return TemplateStructureVo.of(template.getContent(), true).getContent();
    }

    private DocumentTemplateEntity getOwned(Long templateId) {
        return this.documentTemplateRepository.findByIdAndOwnerId(templateId, CurrentUser.id())
                .orElseThrow(() -> new ApiException(ErrorCode.TEMPLATE_NOT_FOUND));
    }

    private void checkType(DocumentTemplateEntity template, DocumentType documentType) {
        if (documentType == DocumentType.COVER_LETTER || template.getDocumentType() != documentType) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private void checkRevision(DocumentTemplateEntity template, Long revision) {
        if (revision == null || revision < 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        if (!revision.equals(template.getRevision())) {
            throw new ApiException(ErrorCode.DOCUMENT_REVISION_CONFLICT);
        }
    }
}
