package com.moon.catchup.service.guid;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.guid.CompanyChangeVo;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidImageVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.guid.PortfolioReferenceEntity;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.PortfolioReferenceRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.generation.GenerationInputService;
import com.moon.catchup.service.template.WritingSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 현재 문서 한 건과 해당 파일만 새 문서에 귀속시킨다. */
@Service
@RequiredArgsConstructor
public class DocumentCopyServiceImpl implements DocumentCopyService {
    private final GuidRepository guidRepository;
    private final SourceRepository sourceRepository;
    private final PortfolioReferenceRepository portfolioReferenceRepository;
    private final GuidVersionRecorder guidVersionRecorder;
    private final GuidImageStorage guidImageStorage;
    private final GenerationInputService generationInputService;
    private final GuidService guidService;

    /** {@inheritDoc} */
    @Override
    @Transactional
    public long create(long documentId, Instant updatedAt) {
        GuidEntity original = this.lock(documentId, updatedAt);
        Map<String, Object> content = CopyMaterials.resolve(original.getContent(), this.sourceRepository, null);
        // 사본을 다시 복제해도 미승인 변경을 승인한 것으로 처리하지 않는다.
        if (!Boolean.TRUE.equals(content.get("documentCopy"))) {
            CopyMaterials.approve(content, CopyMaterials.factVersions(content, this.sourceRepository));
        }
        content.put("documentCopy", true);
        Map<String, Object> settings = WritingSettings.resolve(this.sourceRepository,
                (Map<?, ?>) content.get("templateStructure"), content.remove("writingSettings"), null, true, null);
        if (!settings.isEmpty()) content.put("writingSettings", WritingSettings.stored(settings));
        GuidEntity copy = this.guidRepository.save(new GuidEntity(original.getGuidType(), original.getTitle() + " 사본", content));
        long copyId = copy.getGuidId();
        for (UUID id : this.portfolioReferenceRepository.getReferenceIds(documentId)) {
            PortfolioReferenceEntity file = this.portfolioReferenceRepository.findByGuidIdAndReferenceId(documentId, id)
                    .orElseThrow(() -> new ApiException(ErrorCode.ATTACHMENT_NOT_FOUND));
            this.portfolioReferenceRepository.save(new PortfolioReferenceEntity(copyId, file.getFileName(),
                    file.getContentType(), file.getOriginal(), List.of(file.getAnalysisImages())));
        }
        for (GuidImageVo image : GuidImageVo.restoreList(content)) {
            this.guidImageStorage.duplicate(documentId, copyId, image);
        }
        this.guidVersionRecorder.createInitial(copy);
        return copyId;
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public Instant updateCompany(long documentId, CompanyChangeVo req) {
        GuidEntity copy = this.lock(documentId, req.getUpdatedAt());
        if (!Boolean.TRUE.equals(copy.getContent().get("documentCopy"))
                || this.getSource(req.getCompanyId()).getType() != SourceType.TARGET_COMPANY) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        Map<Long, Instant> newFacts = new HashMap<>();
        Set<Long> candidates = new HashSet<>(req.getAccepted());
        candidates.addAll(req.getExcluded());
        if (!candidates.isEmpty()) {
            List<SourceEntity> sourceList = this.sourceRepository.findOwnedSources(candidates);
            if (sourceList.size() != candidates.size()) throw new ApiException(ErrorCode.SOURCE_NOT_FOUND);
            if (sourceList.stream().map(GenerationSourceInputVo::from).anyMatch(source -> !source.isFactSource())) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
            for (SourceEntity source : sourceList) {
                if (req.getAccepted().contains(source.getId())) newFacts.put(source.getId(), source.getUpdatedAt());
            }
        }
        GuidVo document = this.guidService.get(documentId);
        if (req.getAccepted().stream().anyMatch(document.getChangedFacts()::containsKey)) {
            throw new ApiException(ErrorCode.COPY_SOURCE_CHANGED);
        }
        if (!this.generationInputService.writablePositions(document).containsAll(req.getPositions())) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        Map<String, Object> content = CopyMaterials.resolve(copy.getContent(), this.sourceRepository, req);
        CopyMaterials.approve(content, newFacts);
        return this.guidVersionRecorder.edit(copy, () -> copy.update(copy.getTitle(), content));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public Instant approveFact(long documentId, long sourceId, Instant updatedAt, Instant sourceUpdatedAt) {
        GuidEntity copy = this.lock(documentId, updatedAt);
        if (!Boolean.TRUE.equals(copy.getContent().get("documentCopy"))) throw new ApiException(ErrorCode.INVALID_REQUEST);
        SourceEntity source = this.sourceRepository.findForUpdate(sourceId)
                .orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
        if (!sourceUpdatedAt.equals(source.getUpdatedAt())
                || !sourceUpdatedAt.equals(CopyMaterials.factVersions(copy.getContent(), this.sourceRepository).get(sourceId))) {
            throw new ApiException(ErrorCode.COPY_SOURCE_CHANGED);
        }
        Map<String, Object> content = new HashMap<>(copy.getContent());
        CopyMaterials.approve(content, Map.of(sourceId, sourceUpdatedAt));
        return this.guidVersionRecorder.edit(copy, () -> copy.update(copy.getTitle(), content));
    }

    private SourceEntity getSource(long sourceId) {
        return this.sourceRepository.findById(sourceId).orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
    }

    private GuidEntity lock(long documentId, Instant updatedAt) {
        GuidEntity document = this.guidRepository.findForUpdateByGuidId(documentId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        if (!document.getUpdatedAt().equals(updatedAt)) throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        if (this.guidRepository.hasActiveGeneration(documentId)) throw new ApiException(ErrorCode.GUID_GENERATION_ACTIVE);
        return document;
    }
}
