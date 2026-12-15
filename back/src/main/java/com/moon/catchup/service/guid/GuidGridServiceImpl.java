package com.moon.catchup.service.guid;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidImageVo;
import com.moon.catchup.domain.guid.GuidTableVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.source.SourceAttachmentEntity;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.source.SourceAttachmentRepository;
import com.moon.catchup.service.source.SourceAttachmentCleanup;
import com.moon.catchup.service.source.SourceAttachmentTransactionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 그리드 표와 이미지 사본의 변경을 가이드 행 잠금과 수정 시각으로 직렬화한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class GuidGridServiceImpl implements GuidGridService {
    private final GuidRepository guidRepository;
    private final SourceAttachmentRepository sourceAttachmentRepository;
    private final SourceAttachmentTransactionService sourceAttachmentTransactionService;
    private final GuidImageStorage guidImageStorage;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final TransactionTemplate transactionTemplate;

    @Override
    @Transactional
    public Instant updateTable(long guidId, Instant expectedUpdatedAt, GuidTableVo table) {
        GuidEntity guid = this.lockTarget(guidId, expectedUpdatedAt, table.getPageNumber(), table.getBlockId(),
                TemplateBlockType.TABLE);
        return this.save(guid, "tables", table.getPageNumber(), table.getBlockId(), table.toStoredFields());
    }

    @Override
    @Transactional
    public Instant deleteTable(long guidId, Instant expectedUpdatedAt, int pageNumber, int blockId) {
        GuidEntity guid = this.lockTarget(guidId, expectedUpdatedAt, pageNumber, blockId, TemplateBlockType.TABLE);
        return this.save(guid, "tables", pageNumber, blockId, null);
    }

    @Override
    public Instant updateImage(long guidId, Instant expectedUpdatedAt, int pageNumber, int blockId,
                               UUID attachmentId, String alt) {
        UUID imageId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        String key = GuidImageStorage.key(guidId, imageId);
        this.sourceAttachmentTransactionService.createAttempt(requestId, List.of(key));
        try {
            return this.transactionTemplate.execute(status -> {
                this.sourceAttachmentRepository.lockAttempt(requestId, false)
                        .filter(attempt -> !attempt.isCompleted() && attempt.getObjectKeys().equals(List.of(key)))
                        .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_ERROR));
                GuidEntity guid = this.lockTarget(guidId, expectedUpdatedAt, pageNumber, blockId,
                        TemplateBlockType.IMAGE_PLACEHOLDER);
                SourceAttachmentEntity attachment = this.sourceAttachmentRepository.findForShareById(attachmentId)
                        .orElseThrow(() -> new ApiException(ErrorCode.ATTACHMENT_NOT_FOUND));
                GuidImageVo image = this.guidImageStorage.copy(guidId, pageNumber, blockId, imageId, alt, attachment);
                this.sourceAttachmentRepository.deleteAttempt(requestId);
                return this.save(guid, "images", pageNumber, blockId, image.toStoredFields());
            });
        } catch (RuntimeException failure) {
            try {
                this.sourceAttachmentTransactionService.cleanup(requestId, false);
            } catch (RuntimeException cleanupFailure) {
                log.warn("Guide image rollback cleanup will retry: requestId={}", requestId, cleanupFailure);
            }
            throw failure;
        }
    }

    @Override
    @Transactional
    public Instant deleteImage(long guidId, Instant expectedUpdatedAt, int pageNumber, int blockId) {
        GuidEntity guid = this.lockTarget(guidId, expectedUpdatedAt, pageNumber, blockId,
                TemplateBlockType.IMAGE_PLACEHOLDER);
        return this.save(guid, "images", pageNumber, blockId, null);
    }

    @Override
    @Transactional
    public byte[] getImage(long guidId, UUID imageId) {
        GuidEntity guid = this.guidRepository.findForShareByGuidId(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        GuidImageVo image = GuidImageVo.restoreList(guid.getContent()).stream()
                .filter(item -> item.getImageId().equals(imageId)).findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.ATTACHMENT_NOT_FOUND));
        return this.guidImageStorage.read(guidId, image);
    }

    /**
     * 현재 가이드 행을 잠근 후 요청 시각, 그리드 여부, 페이지와 블록 유형을 차례로 검사한다.
     *
     * @param guidId 가이드 식별자
     * @param expectedUpdatedAt 상세 응답의 수정 시각
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @param type 요구하는 블록 유형
     * @return 잠근 가이드
     * @throws ApiException 가이드가 없거나 시각 또는 대상이 일치하지 않는 경우
     */
    private GuidEntity lockTarget(long guidId, Instant expectedUpdatedAt, int pageNumber, int blockId,
                                  TemplateBlockType type) {
        GuidEntity guid = this.guidRepository.findForUpdateByGuidId(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        if (!guid.getUpdatedAt().equals(expectedUpdatedAt)) {
            throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        }
        if (guid.getGuidType() == GuidType.COVER_LETTER || pageNumber < 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        List<GridTemplatePageVo> pageList = GridTemplateStructureVo.from(
                (Map<?, ?>) guid.getContent().get("templateStructure")).getPages();
        if (pageNumber > pageList.size() || pageList.get(pageNumber - 1).getBlocks().stream()
                .noneMatch(block -> block.getId() == blockId && block.getType() == type)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        return guid;
    }

    /**
     * 기존 항목 순서를 유지하고 교체하거나 지운 PNG는 커밋 후 정리한다.
     *
     * @param guid 잠근 가이드
     * @param field JSONB의 tables 또는 images
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @param replacement 새 저장 필드. 삭제 시 null
     * @return 변경이 없으면 기존 시각, 변경한 경우 DB 정밀도의 수정 시각
     */
    private Instant save(GuidEntity guid, String field, int pageNumber, int blockId, Map<String, Object> replacement) {
        Map<String, Object> content = new HashMap<>(guid.getContent());
        List<Object> itemList = new ArrayList<>((List<?>) content.getOrDefault(field, List.of()));
        int index = 0;
        for (Object item : itemList) {
            Map<?, ?> stored = (Map<?, ?>) item;
            if (Integer.valueOf(pageNumber).equals(stored.get("pageNumber"))
                    && Integer.valueOf(blockId).equals(stored.get("blockId"))) {
                if (stored.equals(replacement)) {
                    return guid.getUpdatedAt();
                }
                if ("images".equals(field)) {
                    UUID previousId = UUID.fromString((String) stored.get("imageId"));
                    this.applicationEventPublisher.publishEvent(new SourceAttachmentCleanup.Removed(
                            List.of(GuidImageStorage.key(guid.getGuidId(), previousId))));
                }
                break;
            }
            index++;
        }
        if (index < itemList.size()) {
            itemList.remove(index);
        } else if (replacement == null) {
            return guid.getUpdatedAt();
        }
        if (replacement != null) {
            itemList.add(index, replacement);
        }
        content.put(field, itemList);
        guid.update(guid.getTitle(), content);
        this.guidRepository.flush();
        return this.guidRepository.getStoredUpdatedAt(guid.getGuidId());
    }
}
