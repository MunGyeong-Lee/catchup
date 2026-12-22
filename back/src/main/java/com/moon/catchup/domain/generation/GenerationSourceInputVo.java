package com.moon.catchup.domain.generation;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import lombok.Getter;

/** 선택한 소스의 식별자, 유형, 이름과 현재 상세 값을 보관한다. */
@Getter
public final class GenerationSourceInputVo {
    private final Instant sourceUpdatedAt;
    private final long sourceId;
    private final SourceType sourceType;
    private final String name;
    private final Map<String, Object> details;

    /**
     * 선택한 소스의 메타데이터와 JSONB 상세 값을 복사한다.
     * @param sourceUpdatedAt 소스 수정 시각. 이전 입력은 null
     * @param sourceId 선택한 소스 식별자
     * @param sourceType 선택한 소스 유형
     * @param name 선택한 소스 이름
     * @param details 저장된 JSONB 상세 값
     */
    @JsonCreator
    private GenerationSourceInputVo(
            @JsonProperty("sourceUpdatedAt") Instant sourceUpdatedAt,
            @JsonProperty("sourceId") long sourceId,
            @JsonProperty("sourceType") SourceType sourceType,
            @JsonProperty("name") String name,
            @JsonProperty("details") Map<String, Object> details) {
        this.sourceUpdatedAt = sourceUpdatedAt;
        this.sourceId = sourceId;
        this.sourceType = sourceType;
        this.name = name;
        Map<String, Object> copiedDetails = new LinkedHashMap<>();
        details.forEach((key, value) -> copiedDetails.put(key, copyJsonValue(value)));
        this.details = Collections.unmodifiableMap(copiedDetails);
    }

    /**
     * 저장된 소스에서 선택 입력을 초기화한다.
     * @param source 검증한 소스
     */
    private GenerationSourceInputVo(SourceEntity source) {
        this(source.getUpdatedAt(), source.getId(), source.getType(), source.getName(), snapshot(source));
    }

    /** @return 지원자의 사실을 기록하는 유형인지 여부 */
    @JsonIgnore
    public boolean isFactSource() {
        return this.sourceType == SourceType.CAREER_HISTORY || this.sourceType == SourceType.EXPERIENCE
                || this.sourceType == SourceType.CERTIFICATION;
    }

    /**
     * 레퍼런스는 편집본을 우선해 표현용 분석을 복사한다.
     * @param source 소유자를 확인한 소스
     * @return 접수 당시 상세 값
     */
    private static Map<String, Object> snapshot(SourceEntity source) {
        Map<String, Object> fields = new LinkedHashMap<>(source.getDetails());
        if (source.getType() == SourceType.REFERENCE) {
            Map<String, String> analysis = source.getAnalysisEdit() == null
                    ? source.getAnalysisResult() : source.getAnalysisEdit();
            if (analysis != null) fields.put("analysis", analysis);
        }
        return fields;
    }

    /**
     * 조회한 소스의 상세 값을 엔티티와 독립적으로 복사한다.
     * @param source 검증한 소스
     * @return 불변 소스 입력
     */
    public static GenerationSourceInputVo from(SourceEntity source) {
        return new GenerationSourceInputVo(source);
    }

    /**
     * JSONB의 중첩 객체와 배열까지 불변으로 복사한다.
     * @param value 저장된 JSON 값
     * @return 원래 구조를 유지한 불변 값
     */
    private static Object copyJsonValue(Object value) {
        if (value instanceof Map<?, ?> fields) {
            Map<Object, Object> copiedFields = new LinkedHashMap<>();
            fields.forEach((key, field) -> copiedFields.put(key, copyJsonValue(field)));
            return Collections.unmodifiableMap(copiedFields);
        }
        if (value instanceof List<?> items) {
            return items.stream().map(GenerationSourceInputVo::copyJsonValue).toList();
        }
        return value;
    }

    /**
     * 이번 생성에만 사용할 검증된 상세 값으로 입력을 복사한다.
     * @param updatedAt 저장 후 소스 시각
     * @param details 답변을 합친 사실
     * @return 원본과 독립된 생성 입력
     */
    public GenerationSourceInputVo withDetails(Instant updatedAt, Map<String, Object> details) {
        return new GenerationSourceInputVo(updatedAt, this.sourceId, this.sourceType, this.name, details);
    }

    /**
     * 본문 근거로 사용할 수 있고 값이 없는 필드만 반환한다.
     * @return 진행 중인 이력의 종료일과 이전 규격 입력을 제외한 질문 대상
     */
    @JsonIgnore
    public List<String> getMissingFields() {
        if (this.sourceUpdatedAt == null) return List.of();
        List<String> fieldList = switch (this.sourceType) {
            case EXPERIENCE -> List.of("startMonth", "endMonth", "contribution", "outcome", "technologies");
            case CAREER_HISTORY -> Boolean.TRUE.equals(this.details.get("ongoing"))
                    ? List.of("role", "description") : List.of("role", "endMonth", "description");
            case CERTIFICATION -> List.of("issuer");
            default -> List.of();
        };
        return fieldList.stream().filter(field -> !this.details.containsKey(field)
                || this.details.get(field) instanceof String text && text.isBlank()).toList();
    }
}
