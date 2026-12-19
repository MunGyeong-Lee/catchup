package com.moon.catchup.service.generation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.CoverLetterPageVo;
import com.moon.catchup.domain.guid.CoverLetterParagraphVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidPageVo;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.guid.GuidWritingStyleVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.guid.GuidService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 저장된 가이드와 선택 소스를 읽어 생성 대상과 참고 문맥을 구성한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class GenerationInputService {
    private final GuidService guidService;
    private final SourceRepository sourceRepository;

    /**
     * 저장된 모든 텍스트 블록 또는 자기소개서 문단의 생성 입력을 만든다.
     *
     * <p>가이드 상세 조회로 구조·설정·본문과 기준 시각을 한 번에 읽는다.
     * @param documentId 가이드 식별자
     * @return 가이드 순서의 전체 생성 입력
     * @throws ApiException 가이드, 생성 가능 위치 또는 선택한 소스가 없거나 문체 유형이 잘못된 경우
     */
    public GenerationInputVo createForAll(long documentId) {
        return this.createInput(documentId, Set.of());
    }

    /**
     * 선택한 위치의 생성 입력과 나머지 작성 위치의 참고 문맥을 만든다.
     *
     * <p>식별자가 같은 위치도 페이지가 다르면 별개로 취급한다. 가이드 순서를 사용하며
     * 참고 문맥의 소스 참조는 조회하지 않는다.
     * @param documentId 가이드 식별자
     * @param requestedTargetList 중복과 null이 없는 비어 있지 않은 위치 목록
     * @return 가이드 순서의 선택 생성 입력과 참고 문맥
     * @throws ApiException 요청 위치가 잘못됐거나 가이드 또는 선택한 소스가 없거나 문체 유형이 잘못된 경우
     */
    public GenerationInputVo createForSelected(long documentId, List<GenerationTargetVo> requestedTargetList) {
        if (requestedTargetList == null || requestedTargetList.isEmpty()) {
            throw invalidTargets();
        }
        Set<GenerationTargetVo> requestedTargets = new HashSet<>(requestedTargetList);
        if (requestedTargets.contains(null) || requestedTargets.size() != requestedTargetList.size()) {
            throw invalidTargets();
        }
        return this.createInput(documentId, requestedTargets);
    }

    /**
     * 저장 순서로 후보를 수집하고 선택 대상의 소스만 복사한다.
     * @param documentId 가이드 식별자
     * @param requestedTargets 선택 위치 또는 전체 생성을 나타내는 빈 집합
     * @return 생성 대상 입력과 참고 문맥
     * @throws ApiException 요청 또는 소스 참조가 유효하지 않은 경우
     */
    private GenerationInputVo createInput(long documentId, Set<GenerationTargetVo> requestedTargets) {
        GuidVo guid = this.guidService.get(documentId);
        boolean coverLetter = guid.getContent() instanceof CoverLetterGuidContentVo;
        Map<GenerationTargetVo, String> bodyByPosition = new HashMap<>();
        for (GuidBodyVo body : guid.getBodyList()) {
            GenerationTargetVo position = coverLetter
                    ? GenerationTargetVo.ofParagraph(body.getPageNumber(), body.getTargetId())
                    : GenerationTargetVo.ofBlock(body.getPageNumber(), body.getTargetId());
            bodyByPosition.put(position, body.getText());
        }

        Map<GenerationContextVo, Supplier<GenerationTargetInputVo>> inputsByContext = new LinkedHashMap<>();
        switch (guid.getContent()) {
            case GridGuidContentVo grid -> this.addGridInputs(grid, bodyByPosition, inputsByContext);
            case CoverLetterGuidContentVo letter -> this.addCoverLetterInputs(letter, bodyByPosition, inputsByContext);
        }
        Set<GenerationTargetVo> availableTargets = new HashSet<>();
        inputsByContext.keySet().forEach(context -> availableTargets.add(context.getPosition()));
        if (availableTargets.isEmpty() || !availableTargets.containsAll(requestedTargets)) {
            throw invalidTargets();
        }

        List<GenerationTargetInputVo> targetList = new ArrayList<>();
        List<GenerationContextVo> contextList = new ArrayList<>();
        inputsByContext.forEach((context, input) -> {
            if (requestedTargets.isEmpty() || requestedTargets.contains(context.getPosition())) {
                targetList.add(input.get());
            } else {
                contextList.add(context);
            }
        });
        return GenerationInputVo.of(guid, targetList, contextList, !requestedTargets.isEmpty());
    }

    /**
     * 저장된 그리드 순서로 텍스트 블록의 문맥과 작성 설정을 연결한다.
     * @param content 저장된 그리드형 가이드 콘텐츠
     * @param bodyByPosition 위치별 저장 본문
     * @param inputsByContext 유효한 대상의 문맥과 입력을 추가할 맵
     */
    private void addGridInputs(GridGuidContentVo content, Map<GenerationTargetVo, String> bodyByPosition,
                               Map<GenerationContextVo, Supplier<GenerationTargetInputVo>> inputsByContext) {
        for (GridGuidPageVo page : content.getPages()) {
            int pageNumber = page.getPageNumber();
            List<GridTemplateBlockVo> structureBlockList =
                    content.getTemplateStructure().getPages().get(pageNumber - 1).getBlocks();
            Map<Integer, GuidBlockVo> blockById = new HashMap<>();
            page.getBlocks().forEach(block -> blockById.put(block.getBlockId(), block));
            for (int index = 0; index < structureBlockList.size(); index++) {
                GridTemplateBlockVo structureBlock = structureBlockList.get(index);
                if (structureBlock.getType() == TemplateBlockType.TEXT) {
                    GuidBlockVo block = blockById.get(structureBlock.getId());
                    GenerationTargetVo position = GenerationTargetVo.ofBlock(pageNumber, structureBlock.getId());
                    GenerationContextVo context = GenerationContextVo.of(position, structureBlock.getTitle(), index + 1,
                            bodyByPosition.get(position));
                    inputsByContext.put(context, () -> this.copyTarget(context, block.getMaterials(),
                            block.getWritingStyle(), block.getExample(), null, null));
                }
            }
        }
    }

    /**
     * 저장된 문단 순서로 문항과 문단의 작성 설정을 연결한다.
     * @param content 저장된 자기소개서 콘텐츠
     * @param bodyByPosition 위치별 저장 본문
     * @param inputsByContext 유효한 대상의 문맥과 입력을 추가할 맵
     */
    private void addCoverLetterInputs(CoverLetterGuidContentVo content, Map<GenerationTargetVo, String> bodyByPosition,
                                      Map<GenerationContextVo, Supplier<GenerationTargetInputVo>> inputsByContext) {
        for (CoverLetterPageVo page : content.getPages()) {
            List<CoverLetterParagraphVo> paragraphList = page.getParagraphs();
            for (int index = 0; index < paragraphList.size(); index++) {
                CoverLetterParagraphVo paragraph = paragraphList.get(index);
                GenerationTargetVo position = GenerationTargetVo.ofParagraph(page.getPageNumber(),
                        paragraph.getParagraphId());
                GenerationContextVo context = GenerationContextVo.ofParagraph(position, page.getQuestion(),
                        index + 1, bodyByPosition.get(position), paragraph.getGuidelines());
                inputsByContext.put(context, () -> this.copyTarget(context, page.getMaterials(), null, null,
                        page.getGuidelines(), paragraph.getGuidelines()));
            }
        }
    }

    /**
     * 저장된 대상의 직접 입력과 선택한 소재 및 문체를 복사한다.
     * @param context 대상의 현재 문맥
     * @param materials 소재 설정
     * @param writingStyle 문체 설정
     * @param example 블록 예시
     * @param pageGuidelines 문항 지침
     * @param paragraphGuidelines 문단 지침
     * @return 복사한 작성 입력
     * @throws ApiException 선택한 소스가 없거나 선택한 문체의 유형이 다른 경우
     */
    private GenerationTargetInputVo copyTarget(GenerationContextVo context, GuidMaterialsVo materials,
                                               GuidWritingStyleVo writingStyle, String example,
                                               String pageGuidelines, String paragraphGuidelines) {
        List<GenerationSourceInputVo> materialList = materials == null ? List.of() : materials.getSourceIdList().stream()
                .map(this::getSource).map(GenerationSourceInputVo::from).toList();
        GenerationSourceInputVo styleSource = null;
        if (writingStyle != null && writingStyle.getSourceId() != null) {
            SourceEntity source = this.getSource(writingStyle.getSourceId());
            if (source.getType() != SourceType.WRITING_STYLE) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("writing_style", "선택한 소스는 문체 및 어투 유형이어야 합니다."));
            }
            styleSource = GenerationSourceInputVo.from(source);
        }
        return GenerationTargetInputVo.of(context, materialList, materials == null ? null : materials.getDirectInput(),
                styleSource, writingStyle == null ? null : writingStyle.getDirectInput(), example,
                pageGuidelines, paragraphGuidelines);
    }

    /**
     * 선택된 소스의 현재 저장값을 읽는다.
     * @param sourceId 저장된 소스 참조
     * @return 선택된 소스
     * @throws ApiException 선택한 소스가 없는 경우
     */
    private SourceEntity getSource(long sourceId) {
        return this.sourceRepository.findById(sourceId).orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
    }

    /**
     * 대상 선택에 실패할 때 사용할 공통 오류를 만든다.
     * @return 생성 위치 검증 오류
     */
    private static ApiException invalidTargets() {
        return new ApiException(ErrorCode.VALIDATION_FAILED,
                Map.of("targets", "저장된 페이지의 생성 가능 위치를 중복 없이 지정해 주세요."));
    }
}
