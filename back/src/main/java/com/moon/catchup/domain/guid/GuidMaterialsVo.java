package com.moon.catchup.domain.guid;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 선택한 소재와 직접 입력한 소재를 담는다. */
@Getter
public final class GuidMaterialsVo {
    private final List<GuidSourceSnapshotVo> sources;
    private final String directInput;

    /**
     * 소재 선택과 직접 입력값을 초기화한다.
     *
     * @param sources 선택한 소스 목록
     * @param directInput 직접 입력한 소재
     */
    private GuidMaterialsVo(List<GuidSourceSnapshotVo> sources, String directInput) {
        this.sources = sources;
        this.directInput = directInput;
    }

    /**
     * 소재 선택과 직접 입력값을 담는 값 객체를 만든다.
     *
     * @param sources 선택한 소스 목록
     * @param directInput 직접 입력한 소재
     * @return 초기화한 값 객체
     */
    public static GuidMaterialsVo of(List<GuidSourceSnapshotVo> sources, String directInput) {
        return new GuidMaterialsVo(List.copyOf(sources), directInput);
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private GuidMaterialsVo(Map<?, ?> fields) {
        List<?> storedSourceList = (List<?>) fields.get("sources");
        this.sources = storedSourceList.stream()
                .map(source -> GuidSourceSnapshotVo.from((Map<?, ?>) source))
                .toList();
        this.directInput = (String) fields.get("directInput");
    }

    /**
     * 저장 필드에서 소재 선택과 직접 입력값을 복원한다.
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
        fields.put("sources", this.sources.stream().map(GuidSourceSnapshotVo::toStoredFields).toList());
        if (this.directInput != null) {
            fields.put("directInput", this.directInput);
        }
        return Collections.unmodifiableMap(fields);
    }
}
