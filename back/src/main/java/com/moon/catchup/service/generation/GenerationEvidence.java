package com.moon.catchup.service.generation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.moon.catchup.domain.generation.GenerationEvidenceVo;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 한 블록 또는 문단에서 선택할 수 있는 사실과 실제 사용한 출처를 대조한다.
 * <p>AI가 작성한 문장을 근거별로 검증한다. 회사와 기간, 자격증과 취득일은 서버에서 같은 소스의
 * 값으로 묶어 다른 소스의 날짜를 조합하거나 참고 자료의 문구를 끼워 넣을 수 없게 한다.
 */
public final class GenerationEvidence {
    private static final Pattern CITATION = Pattern.compile("\\[([^\\]]+)]\\s*(.+)");
    private final Map<String, String> facts = new LinkedHashMap<>();
    private final Map<Long, String> sourceFacts = new LinkedHashMap<>();
    private final Set<String> usedTexts = new LinkedHashSet<>();
    private boolean omitted;
    private boolean duplicate;

    /**
     * 접수 당시 본인 소스에서 공개 가능한 사실 단위를 만든다.
     * @param target 현재 작성 위치
     */
    public GenerationEvidence(GenerationTargetInputVo target) {
        for (GenerationSourceInputVo source : target.getMaterialList()) {
            Map<String, Object> details = source.getDetails();
            String prefix = source.getSourceId() + ":";
            if (target.getPreferences().get("writingPlan") instanceof Map<?, ?> plan
                    && plan.get("factIds") instanceof List<?> ids
                    && ids.stream().anyMatch(id -> ((Number) id).longValue() == source.getSourceId())) {
                String field = GenerationTargetInputVo.factField(plan.get("direction").toString());
                this.facts.put(prefix + "experience." + field, details.get(field).toString().strip());
                continue;
            }
            switch (source.getSourceType()) {
                case CERTIFICATION -> {
                    if (details.get("name") instanceof String name && details.get("issuedOn") instanceof String date) {
                        this.facts.put(prefix + "certificate", name + " " + date.replace('-', '.'));
                        if (details.get("issuer") instanceof String issuer && !issuer.isBlank()) {
                            this.facts.put(prefix + "certificate.issuer", issuer.strip());
                        }
                    }
                }
                case CAREER_HISTORY -> this.add(prefix + "career", details,
                        List.of("organization", "role", "startMonth", "endMonth", "description"));
                case EXPERIENCE -> this.add(prefix + "experience", details,
                        List.of("title", "organization", "startMonth", "endMonth", "contribution", "technologies", "outcome"));
                case REFERENCE, TARGET_COMPANY, GUIDE, OTHER_TEXT -> {
                    // 기존 작업 스냅샷에 남은 참고 자료도 제외한다.
                }
            }
        }
    }

    /**
     * 한 이력 또는 경험의 저장 필드를 순서대로 묶는다.
     * @param key 소스와 유형을 포함한 키
     * @param details 저장된 필드
     * @param fieldList 출력 순서
     */
    private void add(String key, Map<String, Object> details, List<String> fieldList) {
        List<String> valueList = new ArrayList<>();
        for (String field : fieldList) {
            Object value = details.get(field);
            if (value instanceof String text && !text.isBlank()) valueList.add(text.strip());
            if (value instanceof List<?> items) {
                items.stream().filter(String.class::isInstance).map(String.class::cast).forEach(valueList::add);
            }
        }
        for (String field : List.of("contribution", "outcome", "description")) {
            if (details.get(field) instanceof String text && !text.isBlank()) {
                this.facts.put(key + "." + field, text.strip().replaceAll("\\R", " "));
            }
        }
        if (!valueList.isEmpty()) this.facts.put(key, String.join(" · ", valueList).replaceAll("\\R", " "));
    }

    /**
     * 제공자에게는 선택한 사실 목록과 따로 작성 지침 및 문체 분석만 제공한다.
     * @param target 해당 블록의 접수 입력
     * @return 소스 원문과 레퍼런스 본문을 제외한 문맥
     */
    public static ObjectNode writingContext(GenerationTargetInputVo target) {
        JsonMapper json = JsonMapper.shared();
        ObjectNode context = json.valueToTree(target);
        context.remove("materialList");
        context.remove("referenceList");
        context.remove("writingStyle");
        context.set("styleHints", json.valueToTree(styleHints(target)));
        return context;
    }

    /**
     * 분석 편집본을 우선해 문체와 구성 힌트만 추출한다.
     * @param target 해당 작성 위치
     * @return 원문을 제외한 분석 결과
     */
    public static List<Object> styleHints(GenerationTargetInputVo target) {
        List<GenerationSourceInputVo> referenceList = new ArrayList<>(target.getReferenceList());
        if (target.getWritingStyle() != null) referenceList.add(target.getWritingStyle());
        return referenceList.stream().map(source -> source.getDetails().get("analysis"))
                .filter(Objects::nonNull).distinct().toList();
    }

    /** @return 문장별 인용 규칙과 이 위치에 허용한 사실 */
    public String instructions() {
        return """
                writingPlan이 있으면 flow를 따라 해당 위치의 방향, 문체, 분량을 적용한다.
                missing은 확인이 필요한 정보다. 계획 자체를 사실로 쓰거나 부족한 내용을 지어내지 않는다.
                서술형 본문은 한국어로 직접 작성한다. 문장마다 맨 앞에 [근거 키]를 붙이고 문장 사이는 |로 구분한다.
                형식 예시 [12:experience]저는 중복 조회를 제거했습니다.|[12:experience]그 결과 응답 시간을 줄였습니다.
                한 문장에는 한 키의 사실만 담고 원문의 핵심어, 회사, 기술, 숫자와 단위를 지킨다. 키만 나열하지 않는다.
                원문에 있는 명사와 동작을 중심으로 조사, 어미, 문장 순서와 연결 표현을 다듬는다.
                자격증명과 취득일은 예외로 12:certificate처럼 키만 쓴다. 발급 기관은 [12:certificate.issuer] 뒤에 적는다. 서버가 자격증명과 취득일을 함께 채운다.
                직접 입력, 문체, 예시, 기존 본문, 참조와 분석은 표현만 참고한다. 근거가 부족한 항목은 ?로 표시한다.
                허용한 사실 목록: """ + JsonMapper.shared().writeValueAsString(this.facts);
    }

    /**
     * 문장별로 키와 문구를 검증해 의역은 그대로 남기고 구조화된 값만 원문으로 채운다.
     * @param answer |로 구분된 인용 문장 또는 자격증 키
     * @return 검증된 문장만 연결한 본문. 전부 생략하면 빈 문자열
     */
    public String resolve(String answer) {
        List<String> textList = new ArrayList<>();
        for (String part : answer.split("\\|", -1)) {
            Matcher citation = CITATION.matcher(part.strip());
            boolean cited = citation.matches();
            String key = cited ? citation.group(1) : part.strip();
            String fact = this.facts.get(key);
            boolean certificate = key.endsWith(":certificate");
            if (fact == null || (certificate ? cited : !cited || !GenerationClaimVerifier.supports(citation.group(2), fact))) {
                this.omitted = true;
                continue;
            }
            String text = cited ? citation.group(2).strip() : fact;
            if (!this.usedTexts.add(text)) {
                this.duplicate = true;
                continue;
            }
            textList.add(text);
            long sourceId = Long.parseLong(key.substring(0, key.indexOf(':')));
            this.sourceFacts.merge(sourceId, fact,
                    (previous, next) -> previous.equals(next) ? previous : previous + " / " + next);
        }
        if (textList.isEmpty() && !this.duplicate) this.omitted = true;
        return String.join(" ", textList);
    }

    /** @return 같은 문구를 한 번만 반영했는지 여부 */
    public boolean hasDuplicate() {
        return this.duplicate;
    }

    /** @return 허용된 근거가 하나라도 있는지 여부 */
    public boolean hasFacts() {
        return !this.facts.isEmpty();
    }

    /** @return 생략한 문장이 있고 반영할 근거가 하나도 없는지 여부 */
    public boolean isFullyOmitted() {
        return this.omitted && this.sourceFacts.isEmpty();
    }

    /** @return 본문에 반영한 사실의 출처와 생략 여부 */
    public GenerationEvidenceVo result() {
        return GenerationEvidenceVo.of(this.sourceFacts, this.omitted);
    }
}
