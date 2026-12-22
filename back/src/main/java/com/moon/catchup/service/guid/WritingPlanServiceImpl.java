package com.moon.catchup.service.guid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.guid.dto.CoverLetterDraftRequest;
import com.moon.catchup.controller.guid.dto.DocumentDraftRequest;
import com.moon.catchup.controller.guid.dto.GridDraftRequest;
import com.moon.catchup.controller.guid.dto.GuidMaterialsRequest;
import com.moon.catchup.controller.guid.dto.WritingPlanRequest;
import com.moon.catchup.controller.guid.dto.WritingSectionRequest;
import com.moon.catchup.controller.template.dto.WritingScopeRequest;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.guid.JobAnalysisVo;
import com.moon.catchup.domain.guid.JobMatchVo;
import com.moon.catchup.domain.guid.WritingPlanVo;
import com.moon.catchup.domain.preference.WritingPreferenceVo;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.service.generation.GenerationEvidence;
import com.moon.catchup.service.generation.GenerationInputService;
import com.moon.catchup.service.preference.WritingPreferenceService;
import com.moon.catchup.service.template.ReferenceTemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 저장된 문서 전체에 대한 제안과 사용자가 확정한 변경을 분리한다.
 * <p>공고별 분석은 한 요청에서 한 번만 수행한다. 외부 응답 대기 중 잠금을 잡지 않는다.
 */
@Service
@RequiredArgsConstructor
public class WritingPlanServiceImpl implements WritingPlanService {
    private final ReferenceTemplateService referenceTemplateService;
    private final GuidService guidService;
    private final GuidRepository guidRepository;
    private final GuidVersionRecorder guidVersionRecorder;
    private final GenerationInputService generationInputService;
    private final JobMatchingService jobMatchingService;
    private final AiParagraphGenerationProvider provider;
    private final WritingPreferenceService writingPreferenceService;

    /** {@inheritDoc} */
    @Override
    public long createDraft(DocumentDraftRequest req) {
        List<String> headingList = List.of("주요 경험");
        ReferenceTemplateVo proposal = null;
        WritingScopeRequest global = req.getWritingSettings() == null ? null : req.getWritingSettings().get("global");
        WritingPreferenceVo preferences = this.writingPreferenceService.get(req.getPreferenceRevision());
        Map<String, Object> settings = new LinkedHashMap<>(preferences.getPersonal());
        Object favorites = settings.remove("references");
        if (global != null) {
            if (global.getRules() != null) settings.put("rules", global.getRules());
            if (global.getTone() != null) settings.put("tone", global.getTone());
            if (global.getDesign() != null) settings.put("design", global.getDesign());
            if (global.getExclusions() != null) settings.put("exclusions", global.getExclusions());
        }
        if (req instanceof GridDraftRequest grid) {
            if (grid.getDesignBrief() != null) settings.put("design", grid.getDesignBrief());
            if (grid.getWritingStyle() != null) {
                settings.remove("tone");
                if (grid.getWritingStyle().getDirectInput() != null) {
                    settings.put("tone", grid.getWritingStyle().getDirectInput());
                }
            }
        }
        String rules = settings.size() == 1 && settings.containsKey("rules") ? settings.get("rules").toString()
                : settings.isEmpty() ? "" : JsonMapper.shared().writeValueAsString(settings);
        List<Long> referenceList = req.isManual() ? List.of() : draftReferences(req.getWritingSettings(), favorites);
        if (!req.isManual() && !referenceList.isEmpty()) {
            proposal = this.referenceTemplateService.suggest(referenceList,
                    TemplateDocumentType.valueOf(req.getGuidType().name()), rules);
            headingList = proposal.getPages().stream().flatMap(page -> page.getBlocks().stream())
                    .map(GridTemplateBlockVo::getTitle).toList();
        } else if (!req.isManual()) {
            String input = JsonMapper.shared().writeValueAsString(Map.of("type", req.getGuidType(),
                    "rules", rules,
                    "question", req instanceof CoverLetterDraftRequest letter ? Objects.toString(letter.getQuestion(), "") : ""));
            headingList = DocumentOutline.read(this.provider.outlineDocument(input, DocumentOutline.schema()));
        }
        List<Long> matchIdList = null;
        GuidMaterialsRequest materials = req.getMaterials();
        if (!req.isManual() && req.isAutoMaterials() && materials != null && materials.getCompanyId() != null
                && materials.getSourceIds() == null && materials.getDirectInput() == null
                && (materials.getExcludedIds() == null || materials.getExcludedIds().isEmpty())) {
            matchIdList = this.jobMatchingService.analyze(materials.getCompanyId(), "").getMatchList().stream()
                    .limit(9).map(JobMatchVo::getSourceId).toList();
        }
        return this.guidService.createDraft(req, headingList, matchIdList, proposal, preferences.getRevision());
    }

    /**
     * 전체 또는 첫 작성 위치에 고른 자료를 한 번씩만 설계에 전달한다.
     * @param favorites 상속 가능한 개인 레퍼런스
     * @param settings 문서에서 명시한 작성 조건
     * @return 선택 순서를 보존한 참조 ID
     * @throws ApiException 한 위치에서 중복 선택한 자료
     */
    private static List<Long> draftReferences(Map<String, WritingScopeRequest> settings, Object favorites) {
        if (settings == null) settings = Map.of();
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (WritingScopeRequest scope : settings.values()) {
            if (scope == null || scope.getReferences() == null) continue;
            List<Long> referenceList = scope.getReferences();
            if (new HashSet<>(referenceList).size() != referenceList.size() || referenceList.stream().anyMatch(Objects::isNull)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED);
            }
            ids.addAll(referenceList);
        }
        if (favorites instanceof List<?> values && settings.values().stream()
                .noneMatch(scope -> scope != null && scope.getReferences() != null)) {
            values.forEach(id -> ids.add(((Number) id).longValue()));
        }
        return List.copyOf(ids);
    }

    /** {@inheritDoc} */
    @Override
    public WritingPlanVo get(long documentId, boolean suggest) {
        GuidVo guid = this.guidService.get(documentId);
        List<GenerationTargetInputVo> targetList = this.generationInputService.planningTargets(guid);
        Map<String, Map<String, Object>> positions = new LinkedHashMap<>();
        Map<String, Map<Long, String>> reasonsByPosition = new HashMap<>();
        Map<String, Map<String, Object>> sections = new LinkedHashMap<>();
        Map<?, ?> saved = guid.getWritingPlan().get("sections") instanceof Map<?, ?> values ? values : Map.of();
        for (GenerationTargetInputVo target : targetList) {
            Map<Long, String> sources = new LinkedHashMap<>();
            Map<Long, String> reasons = new LinkedHashMap<>();
            for (GenerationSourceInputVo source : target.getMaterialList()) {
                sources.put(source.getSourceId(), source.getName());
                reasons.put(source.getSourceId(), switch (source.getSourceType()) {
                    case CAREER_HISTORY -> "이력 · 소속과 활동 기간 확인";
                    case EXPERIENCE -> "경험 · 담당 역할과 기여 확인";
                    case CERTIFICATION -> "자격증 · 명칭과 취득일 확인";
                    default -> throw new ApiException(ErrorCode.INVALID_REQUEST);
                });
            }
            reasonsByPosition.put(target.planKey(), reasons);
            positions.put(target.planKey(), Map.of("title", Objects.toString(target.getCurrent().getTitle(), ""),
                    "sources", sources, "reasons", reasons, "sharedExperienceIds", target.getMaterialList().stream()
                            .filter(GenerationTargetInputVo::hasSeparateFacts)
                            .map(GenerationSourceInputVo::getSourceId).toList()));
            Map<?, ?> section = saved.get(target.planKey()) instanceof Map<?, ?> value ? value : Map.of();
            List<Long> ids = section.get("sourceIds") instanceof List<?> previous
                    ? previous.stream().map(Number.class::cast).map(Number::longValue).filter(sources::containsKey).toList()
                    : List.copyOf(sources.keySet());
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("sourceIds", ids);
            for (String field : List.of("direction", "tone", "length", "missing")) {
                fields.put(field, Objects.toString(section.get(field),
                        Objects.toString(target.getPreferences().get(field), "")));
            }
            if (ids.isEmpty() && fields.get("missing").equals("") && section.isEmpty()) {
                fields.put("missing", "사실 소재를 선택해 주세요.");
            }
            sections.put(target.planKey(), fields);
        }
        String flow = Objects.toString(guid.getWritingPlan().get("flow"), "");
        if (suggest && !targetList.isEmpty()) {
            List<GenerationTargetInputVo> proposalList = targetList.stream().map(target ->
                    saved.get(target.planKey()) instanceof Map<?, ?> section
                            && section.get("sourceIds") instanceof List<?> ids && ids.isEmpty()
                            ? target.withPlan(guid.getWritingPlan()) : target).toList();
            String input = this.createPrompt(guid, proposalList, reasonsByPosition);
            String output = this.provider.planDocument(input, PlanSuggestions.schema());
            return PlanSuggestions.read(output, guid.getUpdatedAt(), proposalList, positions);
        }
        return WritingPlanVo.of(guid.getUpdatedAt(), flow, sections, positions);
    }

    /**
     * 직접 선택한 사실만 보내고 공고 조건 및 레퍼런스 분석을 별도 필드로 구분한다.
     * @param guid 검토할 문서
     * @param targetList 본문을 제외한 작성 위치
     * @param reasonsByPosition 계획 화면에 함께 표시할 위치별 근거
     * @return 전체 문서 계획 입력
     */
    private String createPrompt(GuidVo guid, List<GenerationTargetInputVo> targetList,
                                Map<String, Map<Long, String>> reasonsByPosition) {
        Map<String, GuidMaterialsVo> materials = new HashMap<>();
        switch (guid.getContent()) {
            case GridGuidContentVo grid -> grid.getPages().forEach(page -> page.getBlocks().forEach(block ->
                    materials.put(page.getPageNumber() + ":b" + block.getBlockId(), block.getMaterials())));
            case CoverLetterGuidContentVo letter -> letter.getPages().forEach(page -> page.getParagraphs().forEach(
                    paragraph -> materials.put(page.getPageNumber() + ":p" + paragraph.getParagraphId(), page.getMaterials())));
        }
        Map<Long, JobAnalysisVo> analyses = new HashMap<>();
        List<Map<String, Object>> sectionList = new ArrayList<>();
        for (GenerationTargetInputVo target : targetList) {
            Map<String, Object> section = new LinkedHashMap<>();
            section.put("key", target.planKey());
            section.put("title", target.getCurrent().getTitle());
            section.put("settings", target.getPreferences());
            section.put("styleHints", GenerationEvidence.styleHints(target));
            section.put("tone", target.getDirectWritingStyle());
            section.put("pageRules", target.getPageGuidelines());
            section.put("paragraphRules", target.getParagraphGuidelines());
            section.put("directMaterial", target.getDirectMaterial());
            Map<Long, Object> facts = new LinkedHashMap<>();
            for (GenerationSourceInputVo source : target.getMaterialList()) {
                Map<String, Object> details = new LinkedHashMap<>(source.getDetails());
                details.keySet().retainAll(List.of("name", "issuedOn", "title", "role", "description",
                        "contribution", "technologies", "outcome", "startMonth", "endMonth", "organization"));
                facts.put(source.getSourceId(), details);
            }
            section.put("facts", facts);
            GuidMaterialsVo selection = materials.get(target.planKey());
            if (selection != null && selection.getCompanyId() != null) {
                section.put("accepted", selection.getRecommendedIds());
                JobAnalysisVo analysis = analyses.computeIfAbsent(selection.getCompanyId(),
                        id -> this.jobMatchingService.analyze(id, ""));
                section.put("posting", analysis.getConditions());
                Map<Long, String> reasons = reasonsByPosition.get(target.planKey());
                for (JobMatchVo match : analysis.getMatchList()) {
                    reasons.computeIfPresent(match.getSourceId(), (id, reason) ->
                            reason + " · 공고 일치 " + String.join(", ", match.getKeywordList()));
                }
                section.put("matches", analysis.getMatchList().stream()
                        .filter(match -> facts.containsKey(match.getSourceId()))
                        .map(match -> Map.of("sourceId", match.getSourceId(), "keywords", match.getKeywordList(),
                                "score", match.getScore())).toList());
            }
            sectionList.add(section);
        }
        return JsonMapper.shared().writeValueAsString(Map.of("title", guid.getTitle(), "type", guid.getGuidType(),
                "sections", sectionList));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void update(long documentId, WritingPlanRequest request) {
        GuidEntity guid = this.guidRepository.findForUpdateByGuidId(documentId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        if (!guid.getUpdatedAt().equals(request.getExpectedUpdatedAt())) {
            throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        }
        Map<String, Object> sections = new LinkedHashMap<>();
        GuidVo document = this.guidService.get(documentId);
        for (GenerationTargetInputVo target : this.generationInputService.planningTargets(document)) {
            WritingSectionRequest section = request.getSections().get(target.planKey());
            List<Long> allowedList = target.getMaterialList().stream().map(GenerationSourceInputVo::getSourceId).toList();
            if (section == null || !allowedList.containsAll(section.getSourceIds())
                    || new HashSet<>(section.getSourceIds()).size() != section.getSourceIds().size()) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
            sections.put(target.planKey(), Map.of("sourceIds", section.getSourceIds(), "tone", section.getTone(),
                    "direction", section.getDirection(), "length", section.getLength(), "missing", section.getMissing()));
        }
        if (sections.isEmpty() || !sections.keySet().equals(request.getSections().keySet())) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        Map<String, Object> content = new HashMap<>(guid.getContent());
        // 직접 작성으로 전환한 위치는 검토 화면에 보내지 않고 기존 계획을 보존한다.
        if (content.get("writingPlan") instanceof Map<?, ?> plan
                && plan.get("sections") instanceof Map<?, ?> previous) {
            previous.forEach((key, value) -> sections.putIfAbsent(key.toString(), value));
        }
        content.put("writingPlan", Map.of("flow", request.getFlow(), "sections", sections));
        this.guidVersionRecorder.edit(guid, () -> guid.update(guid.getTitle(), content));
    }
}
