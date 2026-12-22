package com.moon.catchup.service.generation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 자기소개서의 문항별 답변을 생성하고 문단 ID로 접수 순서를 복원한다. */
@RequiredArgsConstructor
public final class CoverLetterGenerator {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();

    private final AiParagraphGenerationProvider aiParagraphGenerationProvider;

    /**
     * 대상이 있는 문항마다 한 번 호출하고 모든 문항이 검증된 경우에만 초안을 반환한다.
     * @param job 연결과 요청자가 고정된 작업
     * @param input 접수 시점의 자기소개서
     * @return 기존 저장 순서의 문단 목록
     * @throws ApiException 제공자 호출이나 문단 검증에 실패한 경우
     */
    public List<AiGeneratedParagraphVo> generate(GenerationJobEntity job, GenerationInputVo input) {
        return this.generate(job, input, new GenerationQuality(() -> false));
    }

    /**
     * 문항별 생성 후 문제가 있는 문단만 같은 근거 범위로 다시 요청한다.
     * @param job 고정 연결을 가진 작업
     * @param input 접수 입력
     * @param quality 작업 전체의 보정 한도와 진단
     * @return 입력 순서의 후보 문단
     * @throws ApiException 응답 구조 또는 연결 오류
     */
    public List<AiGeneratedParagraphVo> generate(GenerationJobEntity job, GenerationInputVo input,
                                                  GenerationQuality quality) {
        Map<Integer, List<GenerationTargetInputVo>> targetsByPage = input.getTargetList().stream()
                .collect(Collectors.groupingBy(target -> target.getCurrent().getPosition().getPageNumber(),
                        LinkedHashMap::new, Collectors.toList()));
        List<AiGeneratedParagraphVo> paragraphList = new ArrayList<>();
        for (List<GenerationTargetInputVo> targetList : targetsByPage.values()) {
            String request = createRequest(input, targetList);
            String response = this.aiParagraphGenerationProvider.generateCoverLetterAnswer(
                    job.getRequesterId(), job.getConnectionId(), request);
            Map<Integer, String> contentById = parseAnswer(response);
            if (!targetList.stream().map(target -> target.getCurrent().getPosition().getParagraphId())
                    .toList().containsAll(contentById.keySet())) throw invalidAnswer();
            boolean preceding = false;
            for (GenerationTargetInputVo target : targetList) {
                int id = target.getCurrent().getPosition().getParagraphId();
                GenerationQuality.Check check = quality.check(target.getCurrent().getPosition());
                String content = contentById.get(id);
                boolean context = preceding || input.getContextList().stream().anyMatch(item ->
                        item.getPosition().getPageNumber() == target.getCurrent().getPosition().getPageNumber()
                                && item.getOrderInPage() < target.getCurrent().getOrderInPage()
                                && item.getContent() != null && !item.getContent().isBlank());
                while (true) {
                    check.begin();
                    GenerationEvidence evidence = new GenerationEvidence(target);
                    boolean missing = content == null || content.isBlank();
                    boolean tooLong = !missing && content.codePointCount(0, content.length())
                            > GenerationJobExecutor.DraftGenerated.MAX_CODE_POINTS;
                    String text = missing || tooLong ? "" : evidence.resolve(content);
                    if (tooLong) check.reject("잘림 · 문단이 2,000자를 초과해요.");
                    else check.inspect(evidence, text, context, 0);
                    if (check.accept(text) || !evidence.hasFacts() || !check.retry()) {
                        if (missing || tooLong || !text.isBlank() && check.hasRemaining()) throw invalidAnswer();
                        paragraphList.add(AiGeneratedParagraphVo.of(
                                GenerationJobExecutor.targetId(job.getJobId(), paragraphList.size()), content));
                        preceding |= !text.isBlank();
                        break;
                    }
                    ObjectNode correction = (ObjectNode) JSON.readTree(createRequest(input, List.of(target)));
                    correction.put("instructions", input.getInstructions() + check.instructions());
                    correction.putArray("targetParagraphIds").add(id);
                    Map<Integer, String> corrected = parseAnswer(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(
                            job.getRequesterId(), job.getConnectionId(), JSON.writeValueAsString(correction)));
                    if (corrected.keySet().stream().anyMatch(key -> key != id)) throw invalidAnswer();
                    content = corrected.get(id);
                }
            }
        }
        return paragraphList;
    }

    /**
     * 문항 전체를 한 번에 요청하고 각 문단 ID에 해당하는 근거 목록을 별도로 연결한다.
     * @param input 전체 입력
     * @param targetList 한 문항의 대상 목록
     * @return 시스템 지침과 분리한 사용자 입력 JSON
     */
    private static String createRequest(GenerationInputVo input, List<GenerationTargetInputVo> targetList) {
        GenerationTargetInputVo first = targetList.getFirst();
        int pageNumber = first.getCurrent().getPosition().getPageNumber();
        ObjectNode request = JSON.createObjectNode();
        request.put("question", first.getCurrent().getTitle());
        if (!input.getInstructions().isBlank()) request.put("instructions", input.getInstructions());
        request.put("guidelines", first.getPageGuidelines());
        ObjectNode evidenceByParagraph = request.putObject("evidenceByParagraph");
        request.set("styleHints", JSON.valueToTree(GenerationEvidence.styleHints(first)));
        ObjectNode preferences = request.putObject("preferencesByParagraph");
        request.put("directMaterial", first.getDirectMaterial());
        List<GenerationContextVo> contextList = new ArrayList<>();
        Map<Integer, String> guidelinesById = new LinkedHashMap<>();
        for (GenerationTargetInputVo target : targetList) {
            String paragraphId = target.getCurrent().getPosition().getParagraphId().toString();
            preferences.set(paragraphId, JSON.valueToTree(target.getPreferences()));
            evidenceByParagraph.put(paragraphId, new GenerationEvidence(target).instructions());
            contextList.add(target.getCurrent());
            guidelinesById.put(target.getCurrent().getPosition().getParagraphId(), target.getParagraphGuidelines());
        }
        if (input.isSelected()) {
            request.set("targetParagraphIds", JSON.valueToTree(guidelinesById.keySet()));
            input.getContextList().stream().filter(context -> context.getPosition().getPageNumber() == pageNumber)
                    .forEach(contextList::add);
        }
        contextList.sort(Comparator.comparingInt(GenerationContextVo::getOrderInPage));
        ArrayNode paragraphs = request.putArray("paragraphs");
        for (GenerationContextVo context : contextList) {
            int id = context.getPosition().getParagraphId();
            ObjectNode paragraph = paragraphs.addObject();
            paragraph.put("paragraphId", id);
            paragraph.put("guidelines", guidelinesById.getOrDefault(id, context.getParagraphGuidelines()));
            if (input.isSelected()) {
                paragraph.put("content", context.getContent());
            }
        }
        return JSON.writeValueAsString(request);
    }

    /**
     * 응답 구조와 문단 ID 중복을 검사한다.
     * @param response 완료 이벤트의 최종 텍스트
     * @return 문단 ID별 본문
     * @throws ApiException 응답 구조나 ID가 잘못된 경우
     */
    private static Map<Integer, String> parseAnswer(String response) {
        try {
            JsonNode answer = JSON.readTree(response);
            JsonNode paragraphs = answer.path("paragraphs");
            if (answer.size() != 1 || !paragraphs.isArray()) {
                throw invalidAnswer();
            }
            Map<Integer, String> contentById = new HashMap<>();
            for (JsonNode paragraph : paragraphs) {
                JsonNode id = paragraph.path("paragraphId");
                JsonNode content = paragraph.path("content");
                if (paragraph.size() != 2 || !id.isIntegralNumber() || !id.canConvertToInt() || !content.isString()
                        || contentById.putIfAbsent(id.asInt(), content.asString()) != null) {
                    throw invalidAnswer();
                }
            }
            return contentById;
        } catch (JacksonException e) {
            throw invalidAnswer();
        }
    }

    /** @return 제공자 본문을 노출하지 않는 응답 오류 */
    private static ApiException invalidAnswer() {
        return new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
    }
}
