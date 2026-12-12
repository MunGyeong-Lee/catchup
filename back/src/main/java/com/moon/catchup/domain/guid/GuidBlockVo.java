package com.moon.catchup.domain.guid;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import lombok.Getter;

/** 그리드형 템플릿의 블록에 연결한 작성 설정을 담는다. */
@Getter
public final class GuidBlockVo {
    private final int blockId;
    private final GuidMaterialsVo materials;
    private final GuidWritingStyleVo writingStyle;
    private final String example;

    /**
     * 블록 식별자와 작성 설정을 초기화한다.
     *
     * @param blockId 템플릿 블록 식별자
     * @param materials 블록의 작성 소재
     * @param writingStyle 블록의 문체 및 어투
     * @param example 블록의 작성 예시
     */
    private GuidBlockVo(int blockId, GuidMaterialsVo materials, GuidWritingStyleVo writingStyle, String example) {
        this.blockId = blockId;
        this.materials = materials;
        this.writingStyle = writingStyle;
        this.example = example;
    }

    /**
     * 블록 식별자와 작성 설정을 담는 값 객체를 만든다.
     *
     * @param blockId 템플릿 블록 식별자
     * @param materials 블록의 작성 소재
     * @param writingStyle 블록의 문체 및 어투
     * @param example 블록의 작성 예시
     * @return 초기화한 값 객체
     */
    public static GuidBlockVo of(int blockId,
                                 GuidMaterialsVo materials,
                                 GuidWritingStyleVo writingStyle,
                                 String example) {
        return new GuidBlockVo(blockId, materials, writingStyle, example);
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private GuidBlockVo(Map<?, ?> fields) {
        this.blockId = (Integer) fields.get("blockId");
        Map<?, ?> storedMaterials = (Map<?, ?>) fields.get("materials");
        Map<?, ?> storedWritingStyle = (Map<?, ?>) fields.get("writingStyle");
        this.materials = storedMaterials == null ? null : GuidMaterialsVo.from(storedMaterials);
        this.writingStyle = storedWritingStyle == null ? null : GuidWritingStyleVo.from(storedWritingStyle);
        this.example = (String) fields.get("example");
    }

    /**
     * 저장 필드에서 블록 식별자와 작성 설정을 복원한다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static GuidBlockVo from(Map<?, ?> fields) {
        return new GuidBlockVo(fields);
    }

    /**
     * 블록 식별자와 작성 설정을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("blockId", this.blockId);
        if (this.materials != null) {
            fields.put("materials", this.materials.toStoredFields());
        }
        if (this.writingStyle != null) {
            fields.put("writingStyle", this.writingStyle.toStoredFields());
        }
        if (this.example != null) {
            fields.put("example", this.example);
        }
        return Collections.unmodifiableMap(fields);
    }
}
