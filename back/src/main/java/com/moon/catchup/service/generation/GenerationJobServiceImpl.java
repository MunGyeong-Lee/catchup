package com.moon.catchup.service.generation;

import java.util.List;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.generation.dto.GenerationJobRequest;
import com.moon.catchup.controller.generation.dto.GenerationTargetRequest;
import com.moon.catchup.controller.generation.dto.SelectedGenerationJobRequest;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.service.ai.AiAccountConnectionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 설치 연결과 가이드 입력을 고정해 작업 저장 서비스에 전달한다.
 * <p>입력의 반복 읽기와 작업 저장 트랜잭션을 분리해 저장 롤백 후 중복 인덱스만 구분한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GenerationJobServiceImpl implements GenerationJobService {
    private final AiAccountConnectionService aiAccountConnectionService;
    private final GenerationInputService generationInputService;
    private final GenerationJobStorageService generationJobStorageService;
    private final GuidRepository guidRepository;

    /** {@inheritDoc} */
    @Override
    public UUID create(long documentId, GenerationJobRequest request) {
        UUID requesterId = CurrentUser.id();
        if (requesterId != null && !this.guidRepository.existsById(documentId)) {
            throw new ApiException(ErrorCode.GUID_NOT_FOUND);
        }
        AiInstallationConnectionVo installation = this.aiAccountConnectionService.getGenerationConnection();
        if (requesterId == null) requesterId = installation.getLocalUserId();
        if (!requesterId.equals(installation.getLocalUserId())) {
            throw new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED);
        }
        if (request.getRegenerationMode() == null && request.getInstructions() != null) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        List<GenerationTargetVo> targetList = request instanceof SelectedGenerationJobRequest selected
                ? selected.getTargetList().stream().map(GenerationJobServiceImpl::toTarget).toList()
                : List.of();
        GenerationInputVo input;
        if (request.getRegenerationMode() != null) {
            input = this.generationInputService.createForRegeneration(documentId,
                    RegenerationMode.valueOf(request.getRegenerationMode()), request.getInstructions(), targetList);
        } else if (request instanceof SelectedGenerationJobRequest) {
            input = this.generationInputService.createForSelected(documentId, targetList);
        } else {
            input = this.generationInputService.createForAll(documentId);
        }
        if (request instanceof SelectedGenerationJobRequest selected && selected.getExpectedUpdatedAt() != null
                && !selected.getExpectedUpdatedAt().equals(input.getRequestedDocumentUpdatedAt())) {
            throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        }
        if (request.isAllowPageAddition() && !request.isAllowLayoutAdjustment()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        if (request.isAllowLayoutAdjustment()) {
            if (input.getPortfolio() == null || input.getRegenerationMode() == RegenerationMode.BODY) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
            input = input.withPortfolio(input.getPortfolio().withLayoutAdjustment(request.isAllowPageAddition()));
        }
        try {
            UUID jobId;
            if (request instanceof SelectedGenerationJobRequest selected && selected.getClarification() != null) {
                if (input.getTargetList().size() != 1 || request.isAllowLayoutAdjustment()
                        || request.getInstructions() != null || input.getRegenerationMode() != null
                        && input.getRegenerationMode() != RegenerationMode.BODY) {
                    throw new ApiException(ErrorCode.INVALID_REQUEST);
                }
                jobId = this.generationJobStorageService.createClarified(requesterId,
                        installation.getConnectionId(), input, selected.getClarification());
            } else {
                jobId = this.generationJobStorageService.create(requesterId, installation.getConnectionId(), input);
            }
            log.info("Generation job accepted jobId={}", jobId);
            return jobId;
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && "generation_jobs_active_target_unique".equals(violation.getConstraintName())) {
                throw new ApiException(ErrorCode.GENERATION_JOB_DUPLICATE);
            }
            log.error("Generation acceptance failed stage=storeJob");
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }

    /**
     * 검증된 블록 또는 문단 식별자와 페이지 번호를 생성 위치로 변환한다.
     * @param target 두 식별자 중 하나가 있는 선택 대상
     * @return 가이드에서 검증할 생성 위치
     */
    private static GenerationTargetVo toTarget(GenerationTargetRequest target) {
        return target.getBlockId() == null
                ? GenerationTargetVo.ofParagraph(target.getPageNumber(), target.getParagraphId())
                : GenerationTargetVo.ofBlock(target.getPageNumber(), target.getBlockId(), target.getAreaIds());
    }
}
