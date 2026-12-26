package com.moon.catchup.service.generation;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.generation.dto.SourceAnswerRequest;
import com.moon.catchup.controller.generation.dto.SourceClarificationRequest;
import com.moon.catchup.domain.generation.GenerationEvidenceVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.generation.PortfolioInputVo;
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.domain.source.SourceDetailsVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.guid.GuidService;
import com.moon.catchup.service.source.SourceServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 이전 생성 결과와 현재 선택이 일치하는 위치에만 사용자의 답변을 결합한다. */
@Service
@RequiredArgsConstructor
public class SourceClarificationService {
    private final SourceRepository sourceRepository;
    private final SourceServiceImpl sourceService;
    private final GuidService guidService;

    /**
     * 접수 트랜잭션에서 소스를 잠그고 전체 답변과 저장 동의분을 각각 검증한다.
     * <p>과거 입력의 일회성 사실은 복사하지 않는다. 현재 원본에 이번 답변만 더한다.
     * 사용자가 작성한 GUIDE는 사실 보완 대상에서 제외하고 변경을 거부한다.
     * @param previous 요청자가 소유한 이전 작업
     * @param input 가이드 잠금 후 시각을 확인한 선택 입력
     * @param request 보완하려는 소스와 필드별 동의
     * @return 작성 계획의 사실 제한을 다시 적용한 생성 입력
     * @throws ApiException 대상·시각·필드가 일치하지 않거나 기간이 잘못된 경우
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public GenerationInputVo apply(GenerationJobEntity previous, GenerationInputVo input,
                                   SourceClarificationRequest request) {
        GenerationTargetInputVo target = input.getTargetList().getFirst();
        long sourceId = request.getSourceId();
        GenerationInputVo previousInput = previous.getInput();
        GenerationTargetInputVo previousTarget = previousTarget(previous, previousInput, input);
        GenerationSourceInputVo original = findSource(previousTarget, sourceId);
        input = restrictAreas(previousInput, previousTarget, input);
        GenerationSourceInputVo current = findSource(target, sourceId);
        SourceEntity source = this.sourceRepository.findForUpdate(sourceId)
                .orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
        if (source.getType() == SourceType.GUIDE || !source.getUpdatedAt().equals(original.getSourceUpdatedAt())
                || !source.getUpdatedAt().equals(current.getSourceUpdatedAt())
                || source.getType() != original.getSourceType() || !source.getName().equals(original.getName())
                || !source.getDetails().equals(current.getDetails())) {
            throw new ApiException(ErrorCode.SOURCE_CLARIFICATION_CONFLICT);
        }

        Map<String, Object> answers = new HashMap<>();
        Map<String, Object> saved = new HashMap<>(source.getDetails());
        for (SourceAnswerRequest answer : request.getAnswerList()) {
            String field = answer.getField();
            String value = answer.getValue().strip();
            if (!original.getMissingFields().contains(field) || !current.getMissingFields().contains(field)
                    || answers.putIfAbsent(field, value) != null) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
            if (answer.isSave()) saved.put(field, value);
        }
        Map<String, Object> combined = new HashMap<>(source.getDetails());
        combined.putAll(answers);
        SourceDetailsVo details = this.sourceService.validate(source.getType().name(), source.getName(), combined);
        Instant updatedAt = source.getUpdatedAt();
        if (!saved.equals(source.getDetails())) {
            this.sourceService.validate(source.getType().name(), source.getName(), saved);
            this.sourceRepository.update(sourceId, SourceDetailsVo.fromValidated(source.getType(), source.getName(), saved));
            this.sourceRepository.updateTimestamp(sourceId);
            updatedAt = this.sourceRepository.getStoredUpdatedAt(sourceId);
        }
        GenerationTargetInputVo clarified = target.withSource(current.withDetails(updatedAt, details.toStoredFields()))
                .withPlan(this.guidService.get(input.getDocumentId()).getWritingPlan());
        return input.withClarifiedTarget(clarified);
    }

    /**
     * 이전 작업에서 실제 적용된 위치와 문서 수정 시각을 대조한다.
     * @param previous 질문을 제공한 작업
     * @param previousInput 이전 접수 입력
     * @param input 새 생성 요청
     * @return 동일 위치의 이전 입력
     * @throws ApiException 편집 충돌, 잘못된 범위 또는 다른 문서인 경우
     */
    private static GenerationTargetInputVo previousTarget(GenerationJobEntity previous, GenerationInputVo previousInput,
                                                           GenerationInputVo input) {
        if (!Objects.equals(previous.getGuidId(), input.getDocumentId())
                || previous.getStatus() != GenerationJobStatus.SUCCEEDED || previous.getEvidenceList() == null
                || previous.getApplicationStatus() == GenerationJobApplicationStatus.EDIT_CONFLICT
                || previousInput.getRegenerationMode() == RegenerationMode.DESIGN) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        List<GenerationTargetInputVo> targetList = previousInput.getTargetList();
        GenerationTargetVo requested = input.getTargetList().getFirst().getCurrent().getPosition();
        for (int index = 0; index < targetList.size(); index++) {
            GenerationEvidenceVo evidence = previous.getEvidenceList().get(index);
            GenerationTargetVo position = targetList.get(index).getCurrent().getPosition();
            if (evidence.getAppliedPage() != null) {
                position = GenerationTargetVo.ofBlock(evidence.getAppliedPage(), position.getBlockId());
            }
            if (!position.equals(requested)) continue;
            if (!input.getRequestedDocumentUpdatedAt().equals(evidence.getResultUpdatedAt())) {
                throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
            }
            boolean applied = !previous.getDraftContentList().get(index).isBlank();
            if (applied != (input.getRegenerationMode() == RegenerationMode.BODY)) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
            return targetList.get(index);
        }
        throw new ApiException(ErrorCode.INVALID_REQUEST);
    }

    /**
     * 작성 계획과 제외 설정을 통과한 사실 소스만 찾는다.
     * @param target 선택 위치
     * @param sourceId 질문의 소스 식별자
     * @return 해당 위치에 선택된 사실
     * @throws ApiException 연결이 없는 경우
     */
    private static GenerationSourceInputVo findSource(GenerationTargetInputVo target, long sourceId) {
        return target.getMaterialList().stream().filter(source -> source.getSourceId() == sourceId)
                .findFirst().orElseThrow(() -> new ApiException(ErrorCode.INVALID_REQUEST));
    }

    /**
     * 자유 배치의 선택 범위를 이전에 작성했고 현재도 잠기지 않은 영역으로 제한한다.
     * @param previous 이전 작업 입력
     * @param target 이동 전 작성 위치
     * @param input 현재 선택 입력
     * @return 두 작업에서 공통으로 허용한 영역만 남긴 입력
     * @throws ApiException 선택 위치에 허용된 영역이 없는 경우
     */
    private static GenerationInputVo restrictAreas(GenerationInputVo previous, GenerationTargetInputVo target,
                                                   GenerationInputVo input) {
        PortfolioInputVo portfolio = input.getPortfolio();
        if (portfolio == null && previous.getPortfolio() == null) return input;
        if (portfolio == null || previous.getPortfolio() == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
        String previousKey = PortfolioInputVo.key(target.getCurrent().getPosition());
        String currentKey = PortfolioInputVo.key(input.getTargetList().getFirst().getCurrent().getPosition());
        List<String> allowedList = previous.getPortfolio().getTargetAreas().getOrDefault(previousKey, List.of());
        List<String> areaList = portfolio.getTargetAreas().getOrDefault(currentKey, List.of()).stream()
                .filter(allowedList::contains).toList();
        if (areaList.isEmpty()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        return input.withPortfolio(PortfolioInputVo.of(portfolio.getDesignBrief(), portfolio.getReferenceIdList(),
                portfolio.getBlockList(), Map.of(currentKey, areaList)));
    }
}
