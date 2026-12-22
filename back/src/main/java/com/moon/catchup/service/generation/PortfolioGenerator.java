package com.moon.catchup.service.generation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.export.BlockCapacityVo;
import com.moon.catchup.domain.generation.GenerationEvidenceVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.generation.PortfolioInputVo;
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.service.export.BlockCapacityService;
import com.moon.catchup.service.export.DocumentExportInputReader;
import com.moon.catchup.service.guid.GuidService;
import com.moon.catchup.service.guid.PortfolioReferenceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 접수 시점의 자유 배치 가이드를 문서당 한 번 설계하고 AI 블록을 순서대로 생성한다. */
@Service
@RequiredArgsConstructor
public class PortfolioGenerator {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final GuidService guidService;
    private final PortfolioReferenceService portfolioReferenceService;
    private final AiParagraphGenerationProvider aiParagraphGenerationProvider;
    private final GenerationJobStorageService generationJobStorageService;

    /**
     * 저장 버전과 첨부를 확인한 뒤 DB 트랜잭션 밖에서 생성하고 검증된 결과를 함께 반영한다.
     * @param job 선점한 작업
     * @param input 접수할 때 복사한 입력
     * @throws ApiException 편집 충돌, 참조 분석 실패 또는 잘못된 생성 응답이 있는 경우
     */
    public void generate(GenerationJobEntity job, GenerationInputVo input) {
        if (job.getGuidId() == null) {
            throw new ApiException(ErrorCode.GUID_NOT_FOUND);
        }
        GuidVo guid = this.guidService.get(job.getGuidId());
        if (!guid.getUpdatedAt().equals(job.getRequestedDocumentUpdatedAt())) {
            throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        }
        List<GridTemplatePageVo> pageList = ((GridGuidContentVo) guid.getContent()).getTemplateStructure().getPages();
        Map<String, Object> first = pageList.getFirst().getDesign();
        boolean reusePlan = input.getRegenerationMode() != RegenerationMode.ALL
                && first.get("designAnalysis") instanceof String analysis
                && !analysis.isBlank() && first.get("commonStyle") instanceof Map<?, ?>;
        Map<String, Object> plan = reusePlan ? first : this.plan(job, input);
        Map<String, Object> common = fields(plan.get("commonStyle"));
        Map<Integer, Map<String, Object>> designs = new LinkedHashMap<>();
        for (int index = 0; index < pageList.size(); index++) {
            Map<String, Object> page = new LinkedHashMap<>(pageList.get(index).getDesign());
            if (page.isEmpty()) continue;
            if (!reusePlan) {
                page.put("commonStyle", common);
                page.put("designAnalysis", plan.get("designAnalysis"));
            }
            designs.put(index + 1, page);
        }
        List<GuidBodyVo> bodyList = new ArrayList<>();
        List<GenerationEvidenceVo> evidenceList = new ArrayList<>();
        Map<String, String> previous = new LinkedHashMap<>();
        for (GenerationTargetInputVo target : input.getTargetList()) {
            GenerationTargetVo position = target.getCurrent().getPosition();
            String key = PortfolioInputVo.key(position);
            Map<String, Object> page = designs.get(position.getPageNumber());
            Map<String, Object> blocks = fields(page.get("blocks"));
            String blockId = position.getBlockId().toString();
            Map<String, Object> block = fields(blocks.get(blockId));
            List<String> selected = input.getPortfolio().getTargetAreas().get(key);
            BlockCapacityVo capacity = BlockCapacityService.measure(block, common);
            RegenerationMode mode = input.getRegenerationMode();
            boolean restricted = mode == RegenerationMode.BODY || mode == RegenerationMode.DESIGN;
            String prompt = blockPrompt(input, target, key, selected, common, capacity, previous, restricted);
            if (mode != null) {
                prompt += "\n재생성 범위: " + mode + "\n추가 요청: " + input.getInstructions()
                        + "\n현재 구성: " + PortfolioRegeneration.describe(block, selected, mode);
                if (reusePlan) prompt += "\n기존 디자인 분석: " + first.get("designAnalysis");
            }
            GenerationEvidence evidence = new GenerationEvidence(target);
            if (mode != RegenerationMode.DESIGN) {
                prompt += "\n" + evidence.instructions() + "\nTEXT의 text와 카드 value는 문장별 근거를 붙여 작성하고 카드 제목은 성과, label은 항목으로 쓴다.";
            }
            String response = this.aiParagraphGenerationProvider.generatePortfolio(job.getRequesterId(),
                    job.getConnectionId(), prompt, List.of(), false);
            if (mode != RegenerationMode.DESIGN) {
                ObjectNode answer = (ObjectNode) JSON.readTree(response);
                if (restricted) {
                    resolveChanges(answer.path("components"), evidence, block);
                } else {
                    selected = resolveAreas(answer, selected, evidence);
                }
                if (evidence.isFullyOmitted()) {
                    evidenceList.add(GenerationEvidenceVo.of(Map.of(), true));
                    bodyList.add(GuidBodyVo.of(position.getPageNumber(), position.getBlockId(), ""));
                    continue;
                }
                response = JSON.writeValueAsString(answer);
            }
            evidenceList.add(evidence.result());
            Map<String, Object> updated = restricted
                    ? PortfolioRegeneration.apply(response, block, selected, mode, common)
                    : PortfolioComponents.replace(response, block, selected, common);
            BlockCapacityVo actual = BlockCapacityService.measure(updated, common);
            updated.put("overflowLines", actual.getOverflowLines());
            blocks.put(blockId, updated);
            page.put("blocks", blocks);
            String body = DocumentExportInputReader.getDefaultContent(updated);
            previous.put(key, body);
            bodyList.add(GuidBodyVo.of(position.getPageNumber(), position.getBlockId(), body));
        }
        this.generationJobStorageService.applyPortfolio(job.getJobId(), GuidDesignVo.of(designs), bodyList, evidenceList);
    }

    /**
     * 응답의 영역 ID를 먼저 대조하고 근거가 전혀 없는 영역은 기존 내용을 유지한다.
     * @param answer 블록 응답
     * @param selected 요청 영역
     * @param evidence 블록별 사실 목록
     * @return 반영할 영역 ID
     */
    private static List<String> resolveAreas(ObjectNode answer, List<String> selected, GenerationEvidence evidence) {
        ArrayNode verified = JSON.createArrayNode();
        List<String> remaining = new ArrayList<>(selected);
        List<String> resolved = new ArrayList<>();
        for (JsonNode area : answer.path("areas")) {
            String id = area.path("areaId").asString();
            if (!remaining.remove(id)) throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
            if (resolveArea(area, evidence)) {
                verified.add(area);
                resolved.add(id);
            }
        }
        if (!remaining.isEmpty()) throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        answer.set("areas", verified);
        return resolved;
    }

    /**
     * 새 영역에서는 근거가 없는 본문 요소만 빼고 남은 구분선을 정리한다.
     * @param area 제공자가 반환한 영역
     * @param evidence 블록별 사실 목록
     * @return 작성할 본문 요소가 남았는지 여부
     */
    private static boolean resolveArea(JsonNode area, GenerationEvidence evidence) {
        ArrayNode components = (ArrayNode) area.path("components");
        ArrayNode verified = JSON.createArrayNode();
        boolean removed = false;
        for (JsonNode component : components) {
            if ("TEXT".equals(component.path("type").asString()) && component.path("text").isString()) {
                String text = evidence.resolve(component.get("text").asString());
                if (text.isEmpty()) {
                    removed = true;
                    continue;
                }
                ((ObjectNode) component).put("text", text);
            } else if ("METRIC_CARD".equals(component.path("type").asString())) {
                ArrayNode itemList = JSON.createArrayNode();
                for (JsonNode item : component.path("items")) {
                    String value = evidence.resolve(item.path("value").asString());
                    if (!value.isEmpty()) itemList.addObject().put("label", "항목").put("value", value);
                }
                if (itemList.isEmpty()) {
                    removed = true;
                    continue;
                }
                ((ObjectNode) component).put("title", "성과").set("items", itemList);
            }
            verified.add(component);
        }
        if (!removed) return true;
        for (int index = verified.size() - 1; index >= 0; index--) {
            if ("DIVIDER".equals(verified.get(index).path("type").asString())
                    && (index == 0 || index == verified.size() - 1
                    || "DIVIDER".equals(verified.get(index - 1).path("type").asString()))) {
                verified.remove(index);
            }
        }
        ((ObjectNode) area).set("components", verified);
        return !verified.isEmpty();
    }

    /**
     * 본문 재생성은 기존 ID와 카드 개수를 유지하고 생략한 값만 저장된 문구로 돌린다.
     * @param components 본문 교체 목록
     * @param evidence 해당 블록의 근거
     * @param block 기존 블록
     */
    private static void resolveChanges(JsonNode components, GenerationEvidence evidence, Map<String, Object> block) {
        Map<String, JsonNode> original = new LinkedHashMap<>();
        JsonNode layout = JSON.valueToTree(block);
        for (JsonNode item : layout.path("content")) original.put(item.path("id").asString(), item);
        for (JsonNode component : components) {
            JsonNode previous = original.get(component.path("id").asString());
            if (previous == null) throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
            if (component.has("text")) {
                String text = evidence.resolve(component.path("text").asString());
                ((ObjectNode) component).put("text", text.isEmpty() ? previous.path("text").asString() : text);
            }
            int index = 0;
            for (JsonNode item : component.path("items")) {
                JsonNode old = previous.path("items").path(index++);
                String value = evidence.resolve(item.path("value").asString());
                ((ObjectNode) item).put("label", old.path("label").asString())
                        .put("value", value.isEmpty() ? old.path("value").asString() : value);
            }
        }
    }

    /**
     * 첨부의 시각적 특징은 공통 스타일에만 반영하고 원본과 분석 설명은 본문 생성에 전달하지 않는다.
     * @param job 실행 중인 작업
     * @param input 전체 문서 구조 및 지침
     * @return 검증한 공통 디자인
     */
    private Map<String, Object> plan(GenerationJobEntity job, GenerationInputVo input) {
        PortfolioInputVo portfolio = input.getPortfolio();
        List<String> imageList = this.portfolioReferenceService.getAnalysisImages(
                job.getDocumentId(), portfolio.getReferenceIdList());
        String prompt = """
                문서 구조와 요청에 맞는 %s 디자인을 한 번 설계한다. 참조의 정렬, 색상, 글자 비율과 굵기,
                여백, 카드와 구분선, 이미지 배치와 정보 표현만 한국어로 요약한다. 개인정보와 본문은 인용하지 않는다.
                다음 형태의 JSON만 반환한다. 각 글자 크기는 6~72pt, radius와 gap은 mm, 색은 #RRGGBB이다.
                {"designAnalysis":"시각적 특징 요약","commonStyle":{
                  "heading":{"fontSize":20,"bold":true,"color":"#112233"},
                  "subheading":{"fontSize":14,"bold":true,"color":"#223344"},
                  "body":{"fontSize":11,"bold":false,"color":"#333333"},
                  "accentColor":"#005599","cardColor":"#eef4ff","dividerColor":"#ccddee","radius":2,"gap":3}}
                제목: %s
                문서 요청: %s
                페이지:블록 순서와 역할 및 지침: %s
                """.formatted(input.getGuidType(), input.getTitle(), portfolio.getDesignBrief(), JSON.writeValueAsString(portfolio.getBlockList()));
        if (!input.getInstructions().isBlank()) prompt += "\n전체 재생성 추가 요청: " + input.getInstructions();
        return PortfolioComponents.plan(this.aiParagraphGenerationProvider.generatePortfolio(job.getRequesterId(),
                job.getConnectionId(), prompt, imageList, true));
    }

    /**
     * 현재 블록의 모든 선택 영역을 하나의 요청으로 묶고 앞서 생성한 내용도 문맥으로 제공한다.
     * @param input 문서 입력
     * @param target 블록별 소재와 설정
     * @param key 페이지와 블록의 복합 키
     * @param selected 변경할 영역
     * @param common 공통 스타일
     * @param capacity 영역별 권장량
     * @param previous 이 작업에서 완료한 앞선 블록
     * @param restricted 기존 컴포넌트 ID로 변경 값을 받는지 여부
     * @return 제공자에게 보낼 요청 본문
     */
    private static String blockPrompt(GenerationInputVo input, GenerationTargetInputVo target, String key,
                                      List<String> selected, Map<String, Object> common, BlockCapacityVo capacity,
                                      Map<String, String> previous, boolean restricted) {
        String contract = restricted ? PortfolioRegeneration.instructions(input.getRegenerationMode()) : """
                선택 ID를 각각 정확히 한 번 포함한 {"areas":[{"areaId":"선택 ID","components":[...]}]} 형태의 JSON만 반환한다.
                지원하는 요소를 순서대로 조합한다. 아래 예시의 필드는 모두 필수이며 text, label, value는 문자열이다.
                {"type":"TEXT","role":"body","text":"본문"} role은 heading, subheading, body 중 하나.
                {"type":"DIVIDER"}는 문단이나 카드 사이에서만 사용한다. 첫 요소, 마지막 요소, 연속 사용은 금지한다.
                {"type":"METRIC_CARD","title":"성과","direction":"ROW","items":[{"label":"항목","value":"값"}]}
                카드는 명시된 지표를 강조할 때만 사용한다. 항목 1개 이상, 방향은 ROW 또는 COLUMN.
                블록별 명시적 색상 요청이 있을 때만 TEXT에 color 속성(#RRGGBB)을 추가할 수 있다.
                """;
        return """
                %s 문서에서 현재 블록의 지정한 영역만 한국어로 작성한다. 프로젝트별 기간·역할·기술·성과 수치,
                용어와 문체를 통일하고 다른 프로젝트의 사실이나 수치를 섞지 않는다. 기존 소개를 반복하지 말고
                다른 블록과의 흐름을 잇는다. 현재 블록에 허용한 사실만 근거로 하며 영역 지침과 문맥·예시는 표현만 참고한다.
                고정 문구와 유지할 영역은 출력하지 않는다. 작성 영역마다 권장 분량 안에서 짧고 구체적으로 작성한다.
                %s
                제목: %s
                문서 요청: %s
                공통 스타일: %s
                전체 페이지:블록 순서와 역할, 기존 본문 및 지침: %s
                이미 생성한 본문: %s
                현재 블록: %s
                블록 소재와 설정: %s
                권장 분량: %s
                선택 ID: %s
                """.formatted(input.getGuidType(), contract, input.getTitle(), input.getPortfolio().getDesignBrief(), JSON.writeValueAsString(common),
                JSON.writeValueAsString(input.getPortfolio().getBlockList()), JSON.writeValueAsString(previous), key,
                JSON.writeValueAsString(GenerationEvidence.writingContext(target)), JSON.writeValueAsString(capacity), JSON.writeValueAsString(selected));
    }

    /**
     * 변경할 객체만 복사하고 가이드에서 읽은 원본은 변경하지 않는다.
     * @param source 저장된 디자인 객체
     * @return 사본
     */
    private static Map<String, Object> fields(Object source) {
        Map<String, Object> result = new LinkedHashMap<>();
        ((Map<?, ?>) source).forEach((key, value) -> result.put((String) key, value));
        return result;
    }
}
