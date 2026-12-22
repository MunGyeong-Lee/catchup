package com.moon.catchup.domain.generation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.source.SourceType;
import lombok.Getter;

/** 생성 대상의 현재 본문, 선택 소스와 작성 설정을 담는다. */
@Getter
public final class GenerationTargetInputVo {
    private final GenerationContextVo current;
    private final List<GenerationSourceInputVo> materialList;
    private final List<GenerationSourceInputVo> referenceList;
    private final String directMaterial;
    private final GenerationSourceInputVo writingStyle;
    private final String directWritingStyle;
    private final String example;
    private final Map<String, Object> preferences;
    private final String pageGuidelines;
    private final String paragraphGuidelines;

    /**
     * 대상 문맥과 해당 위치에 적용할 불변 작성 입력을 초기화한다.
     * @param preferences 상속을 적용한 작성 조건과 레퍼런스 분석
     * @param current 대상의 현재 본문과 위치
     * @param materialList 선택한 소재 소스
     * @param referenceList 분리된 참고 자료. 구형 입력은 소재에서 분리한다
     * @param directMaterial 직접 입력한 소재
     * @param writingStyle 선택한 문체 소스
     * @param directWritingStyle 직접 입력한 문체
     * @param example 그리드 블록 예시
     * @param pageGuidelines 자기소개서 문항 지침
     * @param paragraphGuidelines 자기소개서 문단 지침
     */
    @JsonCreator
    private GenerationTargetInputVo(
            @JsonProperty("preferences") Map<String, Object> preferences,
            @JsonProperty("current") GenerationContextVo current,
            @JsonProperty("materialList") List<GenerationSourceInputVo> materialList,
            @JsonProperty("referenceList") List<GenerationSourceInputVo> referenceList,
            @JsonProperty("directMaterial") String directMaterial,
            @JsonProperty("writingStyle") GenerationSourceInputVo writingStyle,
            @JsonProperty("directWritingStyle") String directWritingStyle,
            @JsonProperty("example") String example,
            @JsonProperty("pageGuidelines") String pageGuidelines,
            @JsonProperty("paragraphGuidelines") String paragraphGuidelines) {
        this.preferences = preferences == null ? Map.of() : Map.copyOf(preferences);
        this.current = current;
        this.materialList = materialList.stream().filter(GenerationSourceInputVo::isFactSource).toList();
        this.referenceList = referenceList == null
                ? materialList.stream().filter(source -> !source.isFactSource()).toList() : List.copyOf(referenceList);
        this.directMaterial = directMaterial;
        this.writingStyle = writingStyle;
        this.directWritingStyle = directWritingStyle;
        this.example = example;
        this.pageGuidelines = pageGuidelines;
        this.paragraphGuidelines = paragraphGuidelines;
    }

    /**
     * 문서에서 직접 지정한 문체와 지침을 우선한다.
     * @param settings 해당 위치에서 상속한 표현 설정
     * @return 사실 목록을 변경하지 않은 생성 입력
     */
    public GenerationTargetInputVo withPreferences(Map<String, Object> settings) {
        if (settings.isEmpty()) return this;
        Map<String, Object> effective = new LinkedHashMap<>(settings);
        if (this.writingStyle != null || this.directWritingStyle != null && !this.directWritingStyle.isBlank()) {
            effective.remove("tone");
        }
        if (this.paragraphGuidelines != null && !this.paragraphGuidelines.isBlank()) effective.remove("rules");
        return new GenerationTargetInputVo(effective, this.current, this.materialList, this.referenceList,
                this.directMaterial, this.writingStyle, this.directWritingStyle, this.example,
                this.pageGuidelines, this.paragraphGuidelines);
    }

    /**
     * 페이지 내 블록 또는 문단 ID로 위치를 구분한다.
     * @return 문서 안에서 고유한 계획 키
     */
    public String planKey() {
        return planKey(this.current.getPosition());
    }

    /**
     * 사실 소스를 조회하지 않고 작성 가능 위치의 계획 키를 계산한다.
     * @param position 페이지와 블록 또는 문단
     * @return 문서 안에서 고유한 계획 키
     */
    public static String planKey(GenerationTargetVo position) {
        return position.getPageNumber() + ":" + (position.getBlockId() == null
                ? "p" + position.getParagraphId() : "b" + position.getBlockId());
    }

    /**
     * 행동과 결과가 모두 기록된 경험인지 확인한다. 같은 사실을 두 칸에 복사한 경우는 제외한다.
     * @param source 현재 문항에 선택된 소재
     * @return 두 문단에 구분해 인용할 수 있는지 여부
     */
    public static boolean hasSeparateFacts(GenerationSourceInputVo source) {
        return source.getSourceType() == SourceType.EXPERIENCE
                && source.getDetails().get("contribution") instanceof String action && !action.isBlank()
                && source.getDetails().get("outcome") instanceof String result && !result.isBlank()
                && !action.replaceAll("[\\s\\p{P}]", "").equalsIgnoreCase(result.replaceAll("[\\s\\p{P}]", ""));
    }

    /**
     * 문단 방향에 대응하는 사실 필드를 찾는다.
     * @param direction 검토한 작성 방향
     * @return 역할·실행 또는 성과 필드. 자유 입력 등은 빈 문자열
     */
    public static String factField(String direction) {
        return switch (direction) {
            case "담당 역할 구체화", "해결 과정 설명" -> "contribution";
            case "성과와 근거 제시" -> "outcome";
            default -> "";
        };
    }

    /**
     * 현재 선택에도 남은 계획 소재만 근거로 허용한다. 계획이 없는 기존 위치는 그대로 둔다.
     * @param plan 문서 이력에 저장된 계획
     * @return 전체 흐름과 현재 위치의 지침을 포함한 생성 입력
     */
    public GenerationTargetInputVo withPlan(Map<?, ?> plan) {
        if (!(plan.get("sections") instanceof Map<?, ?> sections)
                || !(sections.get(this.planKey()) instanceof Map<?, ?> section)
                || !(section.get("sourceIds") instanceof List<?> ids)) return this;
        List<Long> plannedIds = ids.stream().map(Number.class::cast).map(Number::longValue).toList();
        List<GenerationSourceInputVo> selectedList = this.materialList.stream()
                .filter(source -> plannedIds.contains(source.getSourceId())).toList();
        Map<String, Object> settings = new LinkedHashMap<>(this.preferences);
        settings.put("flow", plan.get("flow"));
        Map<String, Object> guidance = new LinkedHashMap<>();
        section.forEach((key, value) -> guidance.put(key.toString(), value));
        guidance.put("sourceIds", selectedList.stream().map(GenerationSourceInputVo::getSourceId).toList());
        // 같은 문항의 상호 보완적인 두 문단만 사실 필드를 한정한다. 선택 재생성도 전체 계획으로 판정한다.
        String field = factField(section.get("direction").toString());
        if (this.current.getPosition().getParagraphId() != null && !field.isEmpty()) {
            String prefix = this.current.getPosition().getPageNumber() + ":p";
            String otherField = field.equals("contribution") ? "outcome" : "contribution";
            List<Long> sharedList = selectedList.stream().filter(GenerationTargetInputVo::hasSeparateFacts)
                    .map(GenerationSourceInputVo::getSourceId)
                    .filter(id -> sections.entrySet().stream().anyMatch(entry ->
                            entry.getKey().toString().startsWith(prefix)
                            && entry.getValue() instanceof Map<?, ?> other
                            && otherField.equals(factField(other.get("direction").toString()))
                            && other.get("sourceIds") instanceof List<?> otherIds
                            && otherIds.stream().anyMatch(value -> ((Number) value).longValue() == id)))
                    .toList();
            if (!sharedList.isEmpty()) guidance.put("factIds", sharedList);
        }
        settings.put("writingPlan", guidance);
        return new GenerationTargetInputVo(settings, this.current, selectedList, this.referenceList,
                this.directMaterial, this.writingStyle, this.directWritingStyle, this.example,
                this.pageGuidelines, this.paragraphGuidelines);
    }

    /**
     * 검증된 소스와 저장된 작성 설정으로 대상 입력을 만든다.
     * @param current 대상의 현재 본문과 위치
     * @param materialList 선택 순서를 보존한 소재 소스
     * @param directMaterial 직접 입력한 소재
     * @param writingStyle 선택한 문체 소스
     * @param directWritingStyle 직접 입력한 문체
     * @param example 그리드 블록 예시
     * @param pageGuidelines 자기소개서 문항 지침
     * @param paragraphGuidelines 자기소개서 문단 지침
     * @return 대상별 작성 입력
     */
    public static GenerationTargetInputVo of(GenerationContextVo current, List<GenerationSourceInputVo> materialList,
                                             String directMaterial, GenerationSourceInputVo writingStyle,
                                             String directWritingStyle, String example, String pageGuidelines,
                                             String paragraphGuidelines) {
        return new GenerationTargetInputVo(Map.of(), current, materialList, null, directMaterial, writingStyle, directWritingStyle,
                example, pageGuidelines, paragraphGuidelines);
    }

    /**
     * 지정한 소스만 새 입력으로 교체한다.
     * @param clarified 검증한 보완 사실
     * @return 나머지 자료와 작성 설정을 보존한 대상
     */
    public GenerationTargetInputVo withSource(GenerationSourceInputVo clarified) {
        List<GenerationSourceInputVo> sourceList = this.materialList.stream()
                .map(source -> source.getSourceId() == clarified.getSourceId() ? clarified : source).toList();
        return new GenerationTargetInputVo(this.preferences, this.current, sourceList, this.referenceList,
                this.directMaterial, this.writingStyle, this.directWritingStyle, this.example,
                this.pageGuidelines, this.paragraphGuidelines);
    }
}
