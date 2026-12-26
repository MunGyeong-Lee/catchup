package com.moon.catchup.service.document;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.document.DocumentAssetEntity;
import com.moon.catchup.domain.document.DocumentAssetVo;
import com.moon.catchup.domain.document.DocumentContentVo;
import com.moon.catchup.domain.document.DocumentEditVo;
import com.moon.catchup.domain.document.DocumentEntity;
import com.moon.catchup.domain.document.DocumentImageVo;
import com.moon.catchup.domain.document.DocumentSourceEntity;
import com.moon.catchup.domain.document.DocumentSummaryVo;
import com.moon.catchup.domain.document.DocumentType;
import com.moon.catchup.domain.document.DocumentVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.repository.document.DocumentAssetRepository;
import com.moon.catchup.repository.document.DocumentRepository;
import com.moon.catchup.repository.document.DocumentSourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 문서 쓰기와 이미지 메타데이터를 한 트랜잭션으로 처리한다.
 * <p>템플릿과 소스를 공유 잠금으로 보호한 후 원본 문서를 잠그고 변경 전 revision을 검사한다.
 */
@Service
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocumentServiceImpl implements DocumentService {
    private final DocumentRepository documentRepository;
    private final DocumentSourceRepository documentSourceRepository;
    private final DocumentTemplateService documentTemplateService;
    private final DocumentAssetRepository documentAssetRepository;
    private final DocumentImages documentImages;

    @Override
    @Transactional(readOnly = true)
    public Page<DocumentSummaryVo> getList(int pageNumber, int pageSize, String orderBy) {
        if (pageNumber < 1 || pageSize < 1 || pageSize > 100) throw new ApiException(ErrorCode.VALIDATION_FAILED);
        Map<String, Sort.Direction> orders = new LinkedHashMap<>();
        if (orderBy != null) {
            for (String field : orderBy.split(",", -1)) {
                String[] parts = field.split(":", -1);
                if (parts.length != 2 || !Set.of("title", "documentType", "updatedAt", "documentId").contains(parts[0])
                        || !Set.of("ASC", "DESC").contains(parts[1])
                        || orders.putIfAbsent("documentId".equals(parts[0]) ? "id" : parts[0],
                        Sort.Direction.valueOf(parts[1])) != null) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED);
                }
            }
        }
        orders.putIfAbsent("updatedAt", Sort.Direction.DESC);
        orders.putIfAbsent("id", Sort.Direction.DESC);
        Sort sort = Sort.by(orders.entrySet().stream()
                .map(entry -> new Sort.Order(entry.getValue(), entry.getKey())).toList());
        return this.documentRepository.findAll(PageRequest.of(pageNumber - 1, pageSize, sort))
                .map(DocumentSummaryVo::from);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DocumentVo get(Long documentId) {
        DocumentEntity document = this.documentRepository.findById(documentId)
                .orElseThrow(() -> new ApiException(ErrorCode.DOCUMENT_NOT_FOUND));
        return DocumentVo.from(document, this.documentSourceRepository.findByDocumentIdOrderBySortOrder(documentId)
                .stream().map(DocumentSourceEntity::getSourceId).toList());
    }

    @Override
    @Transactional
    public DocumentVo create(DocumentType type, DocumentEditVo edit, Map<UUID, DocumentImageVo> images) {
        return this.save(null, type, edit, images, false, this.lockReferences(edit));
    }

    @Override
    @Transactional
    public DocumentVo update(Long documentId, Long revision, DocumentEditVo edit, Map<UUID, DocumentImageVo> images) {
        Map<Long, String> sourceTypes = this.lockReferences(edit);
        DocumentEntity original = this.lock(documentId, revision);
        return this.save(original, original.getDocumentType(), edit, images, false, sourceTypes);
    }

    @Override
    @Transactional
    public DocumentVo copy(Long documentId, Long revision, DocumentEditVo edit, Map<UUID, DocumentImageVo> images) {
        Map<Long, String> sourceTypes = this.lockReferences(edit);
        DocumentEntity original = this.lock(documentId, revision);
        return this.save(original, original.getDocumentType(), edit, images, true, sourceTypes);
    }

    @Override
    @Transactional
    public void delete(Long documentId, Long revision) {
        if (revision == null || revision < 0) throw new ApiException(ErrorCode.VALIDATION_FAILED);
        DocumentEntity document = this.lock(documentId, revision);
        this.documentAssetRepository.findByDocumentId(documentId).forEach(this.documentImages::removeAfterCommit);
        this.documentRepository.delete(document);
    }

    @Override
    @Transactional
    public DocumentAssetVo createAsset(Long documentId, DocumentImageVo image) {
        if (this.lock(documentId, null).getDocumentType() == DocumentType.COVER_LETTER) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        this.documentImages.validate(image.getBytes(), image.getContentType());
        return DocumentAssetVo.from(this.write(documentId, UUID.randomUUID(), image));
    }

    @Override
    @Transactional
    public DocumentImageVo getAsset(Long documentId, UUID assetId) {
        this.lock(documentId, null);
        DocumentAssetEntity asset = this.asset(documentId, assetId);
        return DocumentImageVo.of(asset.getFileName(), asset.getContentType(), this.documentImages.read(asset));
    }

    @Override
    @Transactional
    public void deleteAsset(Long documentId, UUID assetId) {
        DocumentEntity document = this.lock(documentId, null);
        DocumentAssetEntity asset = this.asset(documentId, assetId);
        if (DocumentContentVo.of(document.getDocumentType(), document.getContent()).getAssetIds().contains(assetId)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        this.documentAssetRepository.delete(asset);
        this.documentImages.removeAfterCommit(asset);
    }

    private DocumentEntity lock(Long id, Long revision) {
        DocumentEntity document = this.documentRepository.lockOwned(id)
                .orElseThrow(() -> new ApiException(ErrorCode.DOCUMENT_NOT_FOUND));
        if (revision != null && !document.getRevision().equals(revision)) {
            throw new ApiException(ErrorCode.DOCUMENT_REVISION_CONFLICT);
        }
        return document;
    }

    private DocumentAssetEntity asset(Long documentId, UUID assetId) {
        return this.documentAssetRepository.findByDocumentIdAndId(documentId, assetId)
                .orElseThrow(() -> new ApiException(ErrorCode.ATTACHMENT_NOT_FOUND));
    }

    private DocumentAssetEntity write(Long documentId, UUID id, DocumentImageVo image) {
        return this.documentAssetRepository.save(this.documentImages.write(documentId, id,
                image.getFileName(), image.getContentType(), image.getBytes()));
    }

    private DocumentVo save(DocumentEntity original, DocumentType type, DocumentEditVo edit,
                            Map<UUID, DocumentImageVo> images, boolean copy, Map<Long, String> sourceTypes) {
        Map<String, Object> requestedContent = edit.getContent();
        if (edit.getTemplateId() != null) {
            if (type == DocumentType.COVER_LETTER) throw new ApiException(ErrorCode.VALIDATION_FAILED);
            if (requestedContent == null) {
                requestedContent = this.documentTemplateService.copyStructure(edit.getTemplateId(), type);
            } else if (this.documentTemplateService.get(edit.getTemplateId()).getDocumentType() != type) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED);
            }
        }
        DocumentContentVo body = DocumentContentVo.of(type, requestedContent);
        if (!body.getAssetIds().containsAll(images.keySet())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        Map<UUID, DocumentAssetEntity> originals = new HashMap<>();
        Map<UUID, UUID> replacements = new HashMap<>();
        for (UUID id : body.getAssetIds()) {
            if (images.containsKey(id)) {
                DocumentImageVo image = images.get(id);
                this.documentImages.validate(image.getBytes(), image.getContentType());
                replacements.put(id, UUID.randomUUID());
            } else {
                if (original == null) throw new ApiException(ErrorCode.ATTACHMENT_NOT_FOUND);
                originals.put(id, this.asset(original.getId(), id));
                replacements.put(id, copy ? UUID.randomUUID() : id);
            }
        }

        Map<String, Object> content = body.copyWithAssets(replacements);
        DocumentEntity target;
        if (original == null || copy) {
            target = this.documentRepository.saveAndFlush(DocumentEntity.builder().documentType(type)
                    .title(edit.getTitle()).templateId(edit.getTemplateId()).content(content).build());
        } else {
            target = original;
            target.update(edit.getTitle(), content, edit.getTemplateId());
            this.documentRepository.flush();
            this.documentSourceRepository.deleteLinks(target.getId());
        }
        int index = 0;
        for (Long id : edit.getSourceIds()) {
            this.documentSourceRepository.save(DocumentSourceEntity.builder().documentId(target.getId())
                    .sourceId(id).sourceType(sourceTypes.get(id)).sortOrder(index++).build());
        }
        images.forEach((id, image) -> this.write(target.getId(), replacements.get(id), image));
        if (copy) {
            for (DocumentAssetEntity asset : originals.values()) {
                this.documentAssetRepository.save(this.documentImages.write(target.getId(),
                        replacements.get(asset.getId()), asset.getFileName(), asset.getContentType(),
                        this.documentImages.read(asset)));
            }
        }
        return DocumentVo.from(target, edit.getSourceIds());
    }

    private Map<Long, String> lockReferences(DocumentEditVo edit) {
        if (edit.getTemplateId() != null) {
            this.documentRepository.lockOwnedTemplate(edit.getTemplateId())
                    .orElseThrow(() -> new ApiException(ErrorCode.TEMPLATE_NOT_FOUND));
        }
        List<Long> sourceIdList = edit.getSourceIds();
        if (sourceIdList.isEmpty()) return Map.of();
        Map<Long, String> types = new HashMap<>();
        for (SourceEntity source : this.documentRepository.lockOwnedSources(sourceIdList)) {
            types.put(source.getId(), source.getType().name());
        }
        if (types.size() != sourceIdList.size()) throw new ApiException(ErrorCode.SOURCE_NOT_FOUND);
        if (types.values().stream().filter("GUIDE"::equals).count() > 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        return types;
    }
}
