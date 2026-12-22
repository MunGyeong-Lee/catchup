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
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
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
     * @param quality 작업 전체의 보정 한도와 진단
     * @throws ApiException 편집 충돌, 참조 분석 실패 또는 잘못된 생성 응답이 있는 경우
     */
    public void generate(GenerationJobEntity job, GenerationInputVo input, GenerationQuality quality) {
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
        List<GenerationTargetVo> moveList = new ArrayList<>();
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
            prompt += "\n문서 전반의 권장 표현: " + common.getOrDefault("elements", List.of());
            if (mode != null) {
                prompt += "\n재생성 범위: " + mode + "\n추가 요청: " + input.getInstructions()
                        + "\n현재 구성: " + PortfolioRegeneration.describe(block, selected, mode, guid.isDocumentCopy());
            }
            GenerationEvidence evidence = new GenerationEvidence(target);
            if (mode != RegenerationMode.DESIGN) {
                prompt += "\n" + evidence.instructions()
                        + "\nTEXT의 text와 모든 value에 근거를 붙인다. METRIC_CARD만 제목은 성과, label은 항목으로 쓴다.";
            }
            GenerationQuality.Check check = quality.check(position);
            String request = prompt;
            Map<String, Object> updated = null;
            GenerationEvidence verified;
            boolean moved;
            while (true) {
                moved = false;
                String response = this.aiParagraphGenerationProvider.generatePortfolio(job.getRequesterId(),
                        job.getConnectionId(), request, List.of(), false);
                check.begin();
                verified = new GenerationEvidence(target);
                String generated = "";
                try {
                    JsonNode answer = JSON.readTree(response);
                    if (!restricted && answer.path("areas").isArray()
                            && answer.path("areas").size() < selected.size()) {
                        check.reject("누락 · 요청한 작성 영역이 빠졌어요.");
                    } else {
                        updated = candidate(answer, block, selected, mode, common, verified, guid.isDocumentCopy());
                    }
                    if (updated != null) {
                        BlockCapacityVo actual = BlockCapacityService.measure(updated, common);
                        if (mode != RegenerationMode.BODY && check.shouldFit(actual.getOverflowLines())) {
                            updated = compactStyle(updated, selected);
                            actual = BlockCapacityService.measure(updated, common);
                            if (actual.getOverflowLines() > 0 && input.getPortfolio().isAllowLayoutAdjustment()) {
                                if (!GenerationLayout.movable(block, selected)) {
                                    check.reject("잘림 · 그룹이나 고정 영역을 보호하려면 직접 배치를 조정해 주세요.");
                                } else {
                                    GenerationLayout layout = GenerationLayout.forTarget(
                                            pageList.get(position.getPageNumber() - 1), blocks, position, moveList);
                                    Map<String, Object> fitted = layout.fit(updated, common, false);
                                    if (fitted == null && input.getPortfolio().isAllowPageAddition()) {
                                        fitted = layout.fit(updated, common, true);
                                        moved = fitted != null;
                                    }
                                    if (fitted != null) {
                                        updated = fitted;
                                        actual = BlockCapacityService.measure(updated, common);
                                    } else {
                                        check.reject(input.getPortfolio().isAllowPageAddition()
                                                ? "잘림 · 새 페이지 한 장에도 들어가지 않아요. 내용을 나눠 주세요."
                                                : "잘림 · 같은 페이지에 빈 공간이 부족해요. 새 페이지 추가를 허용해 주세요.");
                                    }
                                }
                            }
                        }
                        updated.put("overflowLines", actual.getOverflowLines());
                        generated = selectedText(updated, selected);
                        check.inspect(verified, generated, !previous.isEmpty(), actual.getOverflowLines());
                    } else {
                        check.inspect(verified, "", !previous.isEmpty(), 0);
                    }
                } catch (JacksonException exception) {
                    check.reject("디자인 불일치 · 출력 요소의 구조를 읽을 수 없어요.");
                } catch (ApiException exception) {
                    if (exception.getCode() != ErrorCode.AI_GENERATION_INVALID_RESPONSE
                            && exception.getCode() != ErrorCode.VALIDATION_FAILED) throw exception;
                    check.reject("디자인 불일치 · 선택 영역과 허용한 구성 또는 서식이 달라요.");
                }
                if (check.accept(generated)) break;
                updated = null;
                if ((mode != RegenerationMode.DESIGN && !verified.hasFacts()) || !check.retry()) break;
                request = prompt + check.instructions();
            }
            GenerationEvidenceVo result = verified.result().withQuality(check.result());
            if (updated != null && moved) {
                moveList.add(position);
                result = result.withAppliedPage(pageList.size() + moveList.size());
            }
            evidenceList.add(result);
            if (updated == null) {
                if (!verified.isFullyOmitted()) throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
                bodyList.add(GuidBodyVo.of(position.getPageNumber(), position.getBlockId(), ""));
                continue;
            }
            blocks.put(blockId, updated);
            page.put("blocks", blocks);
            String body = DocumentExportInputReader.getDefaultContent(updated);
            previous.put(key, body);
            bodyList.add(GuidBodyVo.of(position.getPageNumber(), position.getBlockId(), body));
        }
        this.generationJobStorageService.applyPortfolio(job.getJobId(), GuidDesignVo.of(designs).withMoves(moveList),
                bodyList, evidenceList);
    }

    /**
     * 간결화 후에도 넘치는 경우 선택한 본문의 줄 간격과 글자 크기만 줄인다.
     * <p>영역에 지정한 값은 유지한다. 배치와 페이지 추가는 별도 허용을 확인한 뒤 처리한다.
     * @param block 간결화한 후보
     * @param selected 잠금 해제한 영역
     * @return 원본을 수정하지 않은 서식 후보
     */
    private static Map<String, Object> compactStyle(Map<String, Object> block, List<String> selected) {
        ObjectNode copy = JSON.valueToTree(block);
        for (JsonNode item : copy.path("content")) {
            String areaId = item.path("areaId").asString("");
            if (!selected.contains(areaId) || !"TEXT".equals(item.path("type").asString())
                    || !"body".equals(item.path("role").asString())) continue;
            boolean fixedStyle = false;
            for (JsonNode area : copy.path("areas")) {
                if (areaId.equals(area.path("id").asString()) && area.has("style")) fixedStyle = true;
            }
            if (fixedStyle) continue;
            ((ObjectNode) item).put("lineHeight", 100);
            for (JsonNode run : item.path("runs")) {
                if (run.path("fontSize").asDouble(0) > 9) {
                    ((ObjectNode) run).put("fontSize", Math.max(9, run.path("fontSize").asDouble() - 1));
                }
            }
        }
        return JSON.convertValue(copy, new TypeReference<Map<String, Object>>() {});
    }

    /**
     * 원본 블록에서 매번 새 후보를 만들어 이전 보정의 내용이나 근거가 섞이지 않게 한다.
     * @param response 제공자 응답
     * @param block 수정 전 블록
     * @param selected 요청 영역
     * @param mode 재생성 범위
     * @param common 공통 서식
     * @param evidence 현재 후보 전용 근거
     * @param documentCopy 사본 본문 서식 보존 여부
     * @return 검증한 후보 또는 작성할 사실이 없으면 null
     * @throws ApiException 영역이나 디자인 계약 위반
     */
    private static Map<String, Object> candidate(JsonNode response, Map<String, Object> block, List<String> selected,
            RegenerationMode mode, Map<String, Object> common, GenerationEvidence evidence, boolean documentCopy) {
        boolean restricted = mode == RegenerationMode.BODY || mode == RegenerationMode.DESIGN;
        if (mode != RegenerationMode.DESIGN) {
            if (!(response instanceof ObjectNode answer)) {
                throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
            }
            if (restricted) resolveChanges(answer.path("components"), evidence, block);
            else selected = resolveAreas(answer, selected, evidence);
            if (evidence.isFullyOmitted()) return null;
        }
        String json = JSON.writeValueAsString(response);
        return restricted ? PortfolioRegeneration.apply(json, block, selected, mode, common, documentCopy)
                : PortfolioComponents.replace(json, block, selected, common);
    }

    /**
     * 고정 문구 및 다른 영역을 중복 검사에서 제외한다.
     * @param block 출력 후보
     * @param selected 허용된 영역
     * @return 비교할 본문
     */
    private static String selectedText(Map<String, Object> block, List<String> selected) {
        List<?> contentList = (List<?>) block.get("content");
        return DocumentExportInputReader.getDefaultContent(Map.of("content", contentList.stream()
                .filter(item -> item instanceof Map<?, ?> component && component.get("areaId") instanceof String id
                        && selected.contains(id)).toList()));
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
        if (!(area.path("components") instanceof ArrayNode components)) {
            throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        }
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
            } else if (PortfolioComponents.isGroup(component.path("type").asString())) {
                if (!resolveGroup((ObjectNode) component, evidence)) {
                    removed = true;
                    continue;
                }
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
     * 묶음의 각 값을 검증하고 자격증은 같은 근거의 이름과 취득일을 별도 편집 칸으로 만든다.
     * @param component 제공자의 다단·표·태그·타임라인
     * @param evidence 현재 블록에 허용된 사실
     * @return 검증을 통과한 항목이 하나 이상 있는지 여부
     * @throws ApiException 항목 배열을 생략하거나 비운 경우
     */
    private static boolean resolveGroup(ObjectNode component, GenerationEvidence evidence) {
        if (!component.path("items").isArray() || component.path("items").isEmpty()) {
            throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        }
        ArrayNode itemList = JSON.createArrayNode();
        boolean certificates = true;
        for (JsonNode item : component.path("items")) {
            String key = item.path("value").asString("").strip();
            String value = evidence.resolve(key);
            if (value.isEmpty()) continue;
            ObjectNode field = itemList.addObject();
            if (key.matches("[0-9]+:certificate") && value.lastIndexOf(' ') > 0) {
                int date = value.lastIndexOf(' ');
                field.put("label", value.substring(0, date)).put("value", value.substring(date + 1));
            } else {
                certificates = false;
                if (!"TAGS".equals(component.path("type").asString())) {
                    String label = item.path("label").asString("");
                    if (key.matches("\\[[0-9]+:experience[.]contribution].*")) label = "기여";
                    else if (key.matches("\\[[0-9]+:experience[.]outcome].*")) label = "성과";
                    else if (!List.of("기간", "기술", "역할", "프로젝트", "기관", "경험").contains(label)) label = "경험";
                    field.put("label", label);
                }
                field.put("value", value);
            }
        }
        component.set("items", itemList);
        component.put("certificates", certificates);
        return !itemList.isEmpty();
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
                String key = item.path("value").asString();
                String value = evidence.resolve(key);
                String label = old.path("label").asString("");
                if (previous.has("variant") && key.matches("[0-9]+:certificate") && value.lastIndexOf(' ') > 0) {
                    int date = value.lastIndexOf(' ');
                    label = value.substring(0, date);
                    value = value.substring(date + 1);
                }
                ((ObjectNode) item).put("label", label)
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
                참고 범위 안에서 반복할 표현을 commonStyle.elements 배열로 선택한다.
                허용어는 BULLET, NUMBER, DIVIDER, METRIC_CARD, TABLE, COLUMNS, TAGS, TIMELINE이다.
                문서 유형에 맞춰 제목과 부제와 본문의 크기와 굵기 차이를 정하고 모든 페이지에 동일하게 적용한다.
                작성 계획과 표현 참고 범위: %s
                제목: %s
                문서 요청: %s
                페이지:블록 순서와 역할 및 지침: %s
                """.formatted(input.getGuidType(), JSON.writeValueAsString(input.getTargetList().stream()
                        .map(GenerationTargetInputVo::getPreferences).toList()), input.getTitle(),
                        portfolio.getDesignBrief(), JSON.writeValueAsString(portfolio.getBlockList()));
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
                TEXT에는 list(NONE, BULLET, NUMBER), align(LEFT, CENTER, RIGHT, JUSTIFY)을 선택 지정한다.
                프로젝트는 제목(heading), 기간·역할·기술(subheading), 기여와 성과(서로 다른 BULLET) 순으로 구성한다.
                제목과 메타 정보에도 근거를 붙인다. 공통 역할별 글자 크기와 굵기를 사용한다.
                {"type":"COLUMNS","items":[{"label":"기술","value":"근거가 있는 내용"}]}
                같은 형식의 TABLE(두 열 표), TAGS(가로 태그), TIMELINE(시간순), COLUMNS(다단)를 선택한다.
                각 value는 근거 키가 붙은 문장이다. label은 기간, 기술, 역할, 기여, 성과, 프로젝트, 기관, 경험 중 선택한다.
                자격증은 COLUMNS 항목마다 value에 자격증 키만 쓴다. 서버가 이름과 원본 날짜를 두 칸으로 나눈다.
                이미지·좌표·새 블록은 반환하지 않는다. 등록 이미지와 배치는 유지한다. 참조는 표현만 참고한다.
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
