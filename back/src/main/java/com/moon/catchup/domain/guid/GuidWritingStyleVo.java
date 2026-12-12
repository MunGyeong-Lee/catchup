package com.moon.catchup.domain.guid;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import lombok.Getter;

/** 선택한 문체와 직접 입력한 문체를 담는다. */
@Getter
public final class GuidWritingStyleVo {
    private final Long sourceId;
    private final String directInput;

    /**
     * 문체 선택과 직접 입력값을 초기화한다.
     *
     * @param sourceId 선택한 문체 소스 식별자
     * @param directInput 직접 입력한 문체
     */
    private GuidWritingStyleVo(Long sourceId, String directInput) {
        this.sourceId = sourceId;
        this.directInput = directInput;
    }

    /**
     * 문체 선택과 직접 입력값을 담는 값 객체를 만든다.
     *
     * @param sourceId 선택한 문체 소스 식별자
     * @param directInput 직접 입력한 문체
     * @return 문체 작성 설정
     */
    public static GuidWritingStyleVo of(Long sourceId, String directInput) {
        return new GuidWritingStyleVo(sourceId, directInput);
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private GuidWritingStyleVo(Map<?, ?> fields) {
        Object storedSourceId = fields.get("sourceId");
        if (!fields.containsKey("sourceId") && fields.get("source") instanceof Map<?, ?> storedSource) {
            storedSourceId = storedSource.get("sourceId");
        }
        this.sourceId = switch (storedSourceId) {
            case null -> null;
            case Integer sourceId -> sourceId.longValue();
            case Long sourceId -> sourceId;
            default -> throw new IllegalArgumentException("Invalid writing style sourceId");
        };
        this.directInput = (String) fields.get("directInput");
    }

    /**
     * 저장 필드에서 문체 식별자와 직접 입력값을 복원한다. 기존 소스 객체는 식별자만 읽는다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static GuidWritingStyleVo from(Map<?, ?> fields) {
        return new GuidWritingStyleVo(fields);
    }

    /**
     * 문체 선택과 직접 입력값을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (this.sourceId != null) {
            fields.put("sourceId", this.sourceId);
        }
        if (this.directInput != null) {
            fields.put("directInput", this.directInput);
        }
        return Collections.unmodifiableMap(fields);
    }
}
