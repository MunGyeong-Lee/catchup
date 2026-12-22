package com.moon.catchup.domain.generation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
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
}
