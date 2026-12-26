package com.moon.catchup.service.generation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.generation.PortfolioInputVo;
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.CoverLetterPageVo;
import com.moon.catchup.domain.guid.CoverLetterParagraphVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidPageVo;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.guid.GuidWritingStyleVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.export.DocumentExportInputReader;
import com.moon.catchup.service.guid.GuidService;
import com.moon.catchup.service.guid.PortfolioReferenceService;
import com.moon.catchup.service.template.WritingSettings;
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
    private final PortfolioReferenceService portfolioReferenceService;

    /**
     * 직접 작성으로 지정한 위치를 제외하고 텍스트 블록 또는 자기소개서 문단의 생성 입력을 만든다.
     *
     * <p>가이드 상세 조회로 구조·설정·본문과 기준 시각을 한 번에 읽는다.
     * @param documentId 가이드 식별자
     * @return 가이드 순서의 전체 생성 입력
     * @throws ApiException 가이드, 생성 가능 위치 또는 선택한 소스가 없거나 문체 유형이 잘못된 경우
     */
    public GenerationInputVo createForAll(long documentId) {
        return this.createInput(documentId, Set.of(), null);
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
        return this.createInput(documentId, requestedTargets, null);
    }

    /**
     * 재생성 범위와 실제 작성 상태를 확인하고 허용된 대상만 복사한다.
     * @param documentId 저장된 가이드 식별자
     * @param mode 재생성 범위
     * @param instructions 추가 작성 지침
     * @param targetList 전체에서만 빈 목록인 선택 위치
     * @return 범위와 지침이 고정된 재생성 입력
     * @throws ApiException 대상이 없거나 문서와 범위가 맞지 않는 경우
     */
    public GenerationInputVo createForRegeneration(long documentId, RegenerationMode mode, String instructions,
                                                   List<GenerationTargetVo> targetList) {
        Set<GenerationTargetVo> targets = new HashSet<>(targetList);
        if (mode == null || (mode == RegenerationMode.ALL) != targetList.isEmpty()
                || targets.contains(null) || targets.size() != targetList.size()
                || mode != RegenerationMode.BODY && targets.stream().anyMatch(target -> !target.getAreaIds().isEmpty())) {
            throw invalidTargets();
        }
        return this.createInput(documentId, targets, mode).withRegeneration(mode, instructions);
    }

    /**
     * 저장 순서로 후보를 수집하고 선택 대상의 소스만 복사한다.
     * @param documentId 가이드 식별자
     * @param requestedTargets 선택 위치 또는 전체 생성을 나타내는 빈 집합
     * @param mode 재생성 범위 또는 최초 생성이면 null
     * @return 생성 대상 입력과 참고 문맥
     * @throws ApiException 요청 또는 소스 참조가 유효하지 않은 경우
     */
    private GenerationInputVo createInput(long documentId, Set<GenerationTargetVo> requestedTargets, RegenerationMode mode) {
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
        // 이전 작업의 일회성 답변이 반영된 본문은 사본의 사실이나 표현 문맥으로 재전송하지 않는다.
        Map<GenerationTargetVo, String> contextBodies = guid.isDocumentCopy() ? Map.of() : bodyByPosition;
        switch (guid.getContent()) {
            case GridGuidContentVo grid -> this.addGridInputs(grid, contextBodies, inputsByContext);
            case CoverLetterGuidContentVo letter -> this.addCoverLetterInputs(letter, contextBodies, inputsByContext);
        }
        inputsByContext.entrySet().removeIf(entry ->
                Boolean.FALSE.equals(preferences(guid, entry.getKey().getPosition()).get("ai")));
        inputsByContext.replaceAll((context, input) -> () -> {
            GenerationTargetInputVo target = input.get().withPreferences(preferences(guid, context.getPosition()));
            return approvedTarget(guid, target.withPlan(guid.getWritingPlan()));
        });
        if (guid.getContent() instanceof GridGuidContentVo grid
                && grid.getTemplateStructure().getPages().stream().anyMatch(page -> !page.getDesign().isEmpty())) {
            Map<String, Object> first = grid.getTemplateStructure().getPages().getFirst().getDesign();
            List<UUID> referenceIdList = this.portfolioReferenceService.getReferenceIds(documentId);
            // 기존 이력서와 경력기술서는 디자인을 요청한 경우에만 AI 작성 영역을 사용한다.
            if (usesDesignPlan(guid, first, referenceIdList)) {
                return this.createPortfolio(guid, grid, requestedTargets, inputsByContext, bodyByPosition, mode, referenceIdList);
            }
        }
        if (mode != null && (mode != RegenerationMode.BODY
                || requestedTargets.stream().anyMatch(target -> bodyByPosition.getOrDefault(target, "").isBlank()))) {
            throw invalidTargets();
        }
        if (requestedTargets.stream().anyMatch(target -> !target.getAreaIds().isEmpty())) throw invalidTargets();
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
     * 본문, 디자인 요청 및 기존 계획에 의존하지 않고 작성 가능한 위치와 허용 소재를 읽는다.
     * @param guid 소유자 확인을 마친 문서
     * @return 문서 순서의 작성 대상
     * @throws ApiException 사본의 변경된 사실 소스를 아직 승인하지 않은 경우
     */
    public List<GenerationTargetInputVo> planningTargets(GuidVo guid) {
        return this.planningInputs(guid).values().stream().map(Supplier::get).toList();
    }

    /**
     * 회사 교체 대상 확인에는 작성 가능 여부만 사용한다. 다른 블록의 사실 변경은 읽지 않는다.
     * @param guid 현재 문서
     * @return 계획에서 사용 가능한 위치 키
     */
    public Set<String> writablePositions(GuidVo guid) {
        return Set.copyOf(this.planningInputs(guid).keySet());
    }

    /** 작성 가능한 위치를 먼저 확인하고 실제 계획이 필요할 때만 사실과 승인 시각을 대조한다. */
    private Map<String, Supplier<GenerationTargetInputVo>> planningInputs(GuidVo guid) {
        Map<GenerationContextVo, Supplier<GenerationTargetInputVo>> inputs = new LinkedHashMap<>();
        switch (guid.getContent()) {
            case GridGuidContentVo grid -> this.addGridInputs(grid, Map.of(), inputs);
            case CoverLetterGuidContentVo letter -> this.addCoverLetterInputs(letter, Map.of(), inputs);
        }
        boolean designMode = guid.getContent() instanceof GridGuidContentVo grid
                && grid.getTemplateStructure().getPages().stream().anyMatch(page -> !page.getDesign().isEmpty())
                && usesDesignPlan(guid, grid.getTemplateStructure().getPages().getFirst().getDesign(),
                        this.portfolioReferenceService.getReferenceIds(guid.getGuidId()));
        Map<String, Supplier<GenerationTargetInputVo>> writable = new LinkedHashMap<>();
        inputs.forEach((context, input) -> {
            GenerationTargetVo position = context.getPosition();
            Map<String, Object> settings = preferences(guid, position);
            if (Boolean.FALSE.equals(settings.get("ai"))) return;
            if (designMode && guid.getContent() instanceof GridGuidContentVo grid && !settings.containsKey("ai")) {
                Map<String, Object> design = grid.getTemplateStructure().getPages()
                        .get(position.getPageNumber() - 1).getDesign();
                if (!(design.get("blocks") instanceof Map<?, ?> blocks)
                        || !(blocks.get(position.getBlockId().toString()) instanceof Map<?, ?> layout)
                        || !"AI".equals(layout.get("mode"))) return;
            }
            writable.put(GenerationTargetInputVo.planKey(position),
                    () -> approvedTarget(guid, input.get().withPreferences(settings)));
        });
        return writable;
    }

    /**
     * 실제 입력에 포함할 사실만 승인 시각과 대조한다. 다른 위치의 변경은 선택 생성을 막지 않는다.
     * @param guid 계획 또는 생성 대상 문서
     * @param target 소스 조회와 위치별 선택을 마친 입력
     * @return 검토한 사실만 포함된 입력
     * @throws ApiException 사본에서 승인하지 않은 소스 버전일 때
     */
    private static GenerationTargetInputVo approvedTarget(GuidVo guid, GenerationTargetInputVo target) {
        if (guid.isDocumentCopy()) {
            for (GenerationSourceInputVo source : target.getMaterialList()) {
                Object approved = guid.getApprovedFacts().get(Long.toString(source.getSourceId()));
                if (!source.getSourceUpdatedAt().toString().equals(approved)) {
                    throw new ApiException(ErrorCode.COPY_SOURCE_CHANGED);
                }
            }
        }
        return target;
    }

    private static boolean usesDesignPlan(GuidVo guid, Map<String, Object> first, List<UUID> referenceIdList) {
        return guid.getGuidType() == GuidType.PORTFOLIO || !referenceIdList.isEmpty()
                || !Objects.toString(first.get("designBrief"), "").isBlank()
                || !Objects.toString(first.get("designAnalysis"), "").isBlank();
    }

    /**
     * AI 작성 블록만 생성 대상으로 고르고 수동 블록과 이미지 등은 전체 구성에만 포함한다.
     * @param guid 저장된 가이드
     * @param grid 블록형 가이드 페이지
     * @param referenceIdList 접수 시점의 디자인 첨부 버전 목록
     * @param requestedTargets 선택한 블록과 영역
     * @param inputsByContext 소스 조회를 미룬 블록별 설정
     * @param bodyByPosition 저장된 본문
     * @param mode 재생성 범위 또는 최초 생성이면 null
     * @return 문서 디자인 요청과 버전이 고정된 입력
     * @throws ApiException 영역이나 디자인 요청이 유효하지 않거나 저장한 본문과 편집 요소가 다른 경우
     */
    private GenerationInputVo createPortfolio(GuidVo guid, GridGuidContentVo grid, Set<GenerationTargetVo> requestedTargets,
            Map<GenerationContextVo, Supplier<GenerationTargetInputVo>> inputsByContext,
            Map<GenerationTargetVo, String> bodyByPosition, RegenerationMode mode, List<UUID> referenceIdList) {
        List<GridTemplatePageVo> pageList = grid.getTemplateStructure().getPages();
        List<Map<String, Object>> blockList = new ArrayList<>();
        Map<GenerationTargetVo, GenerationTargetVo> selected = new HashMap<>();
        requestedTargets.forEach(target -> selected.put(target, target));
        Map<String, List<String>> targetAreas = new LinkedHashMap<>();
        List<GenerationTargetInputVo> targetList = new ArrayList<>();
        List<GenerationContextVo> contextList = new ArrayList<>();
        Map<GenerationTargetVo, GuidBlockVo> settings = new HashMap<>();
        for (GridGuidPageVo page : grid.getPages()) {
            for (GuidBlockVo block : page.getBlocks()) {
                settings.put(GenerationTargetVo.ofBlock(page.getPageNumber(), block.getBlockId()), block);
            }
        }
        for (int index = 0; index < pageList.size(); index++) {
            GridTemplatePageVo page = pageList.get(index);
            Map<?, ?> blocks = (Map<?, ?>) page.getDesign().getOrDefault("blocks", Map.of());
            for (GridTemplateBlockVo block : page.getBlocks()) {
                GenerationTargetVo position = GenerationTargetVo.ofBlock(index + 1, block.getId());
                Map<?, ?> layout = blocks.get(String.valueOf(block.getId())) instanceof Map<?, ?> value ? value : Map.of();
                String key = PortfolioInputVo.key(position);
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("key", key);
                summary.put("title", Objects.toString(block.getTitle(), ""));
                summary.put("type", block.getType().name());
                String existing = bodyByPosition.get(position);
                if (!guid.isDocumentCopy()) {
                    summary.put("content", existing == null || existing.isBlank()
                            ? DocumentExportInputReader.getDefaultContent(layout) : existing);
                    if (settings.containsKey(position)) summary.put("guidance", settings.get(position).toStoredFields());
                }
                for (String field : List.of("width", "height", "mode", "designRequest")) {
                    Object value = layout.get(field);
                    if (value instanceof Number || value instanceof String) summary.put(field, value);
                }
                Map<String, Object> resolved = preferences(guid, position);
                if (resolved.get("styleHints") instanceof List<?> hints && !hints.isEmpty()) {
                    summary.put("styleHints", hints);
                }
                if (resolved.get("design") instanceof String design && !design.isBlank()) {
                    summary.put("design", design);
                }
                Object ai = resolved.get("ai");
                if (ai != null) summary.put("mode", Boolean.TRUE.equals(ai) ? "AI" : "MANUAL");
                blockList.add(summary);
                if (block.getType() != TemplateBlockType.TEXT
                        || !(ai == null ? "AI".equals(layout.get("mode")) : Boolean.TRUE.equals(ai))) continue;
                List<Map<String, Object>> areaList = PortfolioComponents.areas(layout);
                summary.put("areas", areaList);
                if (!selected.isEmpty() && !selected.containsKey(position)) continue;
                List<String> areaIdList = areaList.stream().map(area -> (String) area.get("id")).toList();
                Set<String> generated = PortfolioRegeneration.generatedAreas(layout, mode);
                areaIdList = areaIdList.stream()
                        .filter(id -> mode == null ? !generated.contains(id) : generated.contains(id)).toList();
                if (areaIdList.isEmpty()) continue;
                if (existing != null && !existing.isBlank()
                        && !existing.equals(DocumentExportInputReader.getDefaultContent(layout))) {
                    throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
                }
                List<String> chosen = selected.getOrDefault(position, position).getAreaIds();
                if (!areaIdList.containsAll(chosen) || new HashSet<>(chosen).size() != chosen.size()) throw invalidTargets();
                targetAreas.put(key, chosen.isEmpty() ? areaIdList : chosen);
            }
        }
        inputsByContext.forEach((context, input) -> {
            if (targetAreas.containsKey(PortfolioInputVo.key(context.getPosition()))) targetList.add(input.get());
            else contextList.add(context);
        });
        if (targetList.isEmpty() || !selected.isEmpty() && targetList.size() != selected.size()) throw invalidTargets();
        String brief = Objects.toString(pageList.getFirst().getDesign().get("designBrief"), "").strip();
        if (mode != null && mode != RegenerationMode.ALL) {
            Map<String, Object> first = pageList.getFirst().getDesign();
            if (!(first.get("commonStyle") instanceof Map<?, ?>)
                    || !(first.get("designAnalysis") instanceof String analysis) || analysis.isBlank()) throw invalidTargets();
        } else if (brief.isBlank() && referenceIdList.isEmpty()
                && blockList.stream().noneMatch(item -> item.containsKey("styleHints") || item.containsKey("design"))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("designBrief", "디자인 요청사항이나 참조 파일이 필요합니다."));
        }
        return GenerationInputVo.of(guid, targetList, contextList, !selected.isEmpty())
                .withPortfolio(PortfolioInputVo.of(brief, referenceIdList, blockList, targetAreas));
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
                    GuidBlockVo block = blockById.getOrDefault(structureBlock.getId(),
                            GuidBlockVo.of(structureBlock.getId(), null, null, null));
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
     * 소유자를 확인한 뒤 대상별로 이력·경험·자격증과 표현용 참고 자료를 분리해 복사한다.
     * @param context 대상의 현재 문맥
     * @param materials 소재 설정
     * @param writingStyle 문체 설정
     * @param example 블록 예시
     * @param pageGuidelines 문항 지침
     * @param paragraphGuidelines 문단 지침
     * @return 복사한 작성 입력
     * @throws ApiException 선택한 소스가 없거나 추천·문체의 유형이 바뀌거나 공고가 소재에 포함된 경우
     */
    private GenerationTargetInputVo copyTarget(GenerationContextVo context, GuidMaterialsVo materials,
                                               GuidWritingStyleVo writingStyle, String example,
                                               String pageGuidelines, String paragraphGuidelines) {
        List<GenerationSourceInputVo> selectedSourceList = materials == null ? List.of() : materials.getSourceIdList().stream()
                .filter(id -> !materials.getExcludedIds().contains(id))
                .map(this::getSource).map(GenerationSourceInputVo::from).toList();
        // 기존 문서에 연결한 소재가 GUIDE로 바뀌어도 지침을 일반 자료로 전송하지 않는다.
        if (selectedSourceList.stream().anyMatch(source -> source.getSourceType() == SourceType.GUIDE)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("materials", "작성 가이드를 일반 소재로 사용할 수 없어요."));
        }
        // 저장 후 유형이 바뀐 추천과 다른 회사의 공고가 생성 요청에 섞이지 않도록 다시 확인한다.
        if (materials != null && materials.getCompanyId() != null) {
            for (GenerationSourceInputVo source : selectedSourceList) {
                if (source.getSourceType() == SourceType.TARGET_COMPANY
                        || (materials.getRecommendedIds().contains(source.getSourceId()) && !source.isFactSource())) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED,
                            Map.of("materials", "소스 유형이 변경되었어요. 소재를 다시 선택해 주세요."));
                }
            }
        }
        GenerationSourceInputVo styleSource = null;
        if (writingStyle != null && writingStyle.getSourceId() != null) {
            SourceEntity source = this.getSource(writingStyle.getSourceId());
            if (!source.supportsWritingStyle()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("writing_style", "문체 및 어투 범위를 지정한 레퍼런스를 선택해 주세요."));
            }
            styleSource = GenerationSourceInputVo.from(source);
        }
        return GenerationTargetInputVo.of(context, selectedSourceList, materials == null ? null : materials.getDirectInput(),
                styleSource, writingStyle == null ? null : writingStyle.getDirectInput(), example,
                pageGuidelines, paragraphGuidelines);
    }

    /**
     * 문항마다 1부터 시작하는 문단 번호를 소제목 번호와 함께 해석한다.
     * @param guid 대상 문서
     * @param position 생성 위치
     * @return 위치별 작성 지침
     */
    private static Map<String, Object> preferences(GuidVo guid, GenerationTargetVo position) {
        String key = guid.getContent() instanceof CoverLetterGuidContentVo letter
                ? "p" + letter.getTemplateStructure().getPages().get(position.getPageNumber() - 1).getHeadingId()
                        + "_" + position.getParagraphId()
                : "b" + position.getBlockId();
        return WritingSettings.effective(guid.getWritingSettings(), key);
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
