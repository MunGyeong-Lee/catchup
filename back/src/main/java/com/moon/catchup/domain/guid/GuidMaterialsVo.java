package com.moon.catchup.domain.guid;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 선택한 소재와 직접 입력한 소재를 담는다. */
@Getter
public final class GuidMaterialsVo {
    private final List<Long> sourceIdList;
    private final String directInput;

    /**
     * 소재 선택과 직접 입력값을 초기화한다.
     *
     * @param sourceIdList 선택한 소스 식별자 목록
     * @param directInput 직접 입력한 소재
     */
    private GuidMaterialsVo(List<Long> sourceIdList, String directInput) {
        this.sourceIdList = sourceIdList;
        this.directInput = directInput;
    }

    /**
     * 소재 선택과 직접 입력값을 담는 값 객체를 만든다.
     *
     * @param sourceIdList 선택한 소스 식별자 목록
     * @param directInput 직접 입력한 소재
     * @return 초기화한 값 객체
     */
    public static GuidMaterialsVo of(List<Long> sourceIdList, String directInput) {
        return new GuidMaterialsVo(List.copyOf(sourceIdList), directInput);
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private GuidMaterialsVo(Map<?, ?> fields) {
        List<?> storedSourceIdList = (List<?>) fields.get("sourceIds");
        if (storedSourceIdList != null) {
            this.sourceIdList = storedSourceIdList.stream().map(GuidMaterialsVo::readSourceId).toList();
        } else {
            List<?> storedSourceList = (List<?>) fields.get("sources");
            this.sourceIdList = storedSourceList == null ? List.of() : storedSourceList.stream()
                    .map(source -> readSourceId(((Map<?, ?>) source).get("sourceId")))
                    .toList();
        }
        this.directInput = (String) fields.get("directInput");
    }

    /**
     * 저장 필드에서 소재 식별자와 직접 입력값을 복원한다. 기존 소스 객체는 식별자만 읽는다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static GuidMaterialsVo from(Map<?, ?> fields) {
        return new GuidMaterialsVo(fields);
    }

    /**
     * 소재 선택과 직접 입력값을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("sourceIds", this.sourceIdList);
        if (this.directInput != null) {
            fields.put("directInput", this.directInput);
        }
        return Collections.unmodifiableMap(fields);
    }

    /**
     * 저장값의 정수 식별자를 읽는다.
     *
     * @param value JSONB에서 읽은 원본 값
     * @return 소재 소스 식별자
     * @throws IllegalArgumentException 정수 식별자가 아닌 경우
     */
    private static long readSourceId(Object value) {
        return switch (value) {
            case Integer sourceId -> sourceId.longValue();
            case Long sourceId -> sourceId;
            case null, default -> throw new IllegalArgumentException("Invalid material sourceId");
        };
    }
}
