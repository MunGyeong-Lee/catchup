package com.moon.catchup.controller.preference.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.template.TemplateDocumentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 개인 작성 설정 전체 교체 요청을 받는다. */
@Getter
@Schema(description = "revision 외 생략한 설정은 해제")
public class WritingPreferenceRequest {
    /** 조회한 버전 */
    @Schema(description = "마지막으로 조회한 설정 버전", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private UUID revision;

    /** 기본 문체 */
    @Schema(description = "기본 문체")
    @Size(max = 300)
    private String tone;

    /** 디자인 지침 */
    @Schema(description = "색상과 배치 등 디자인 방향")
    @Size(max = 500)
    private String design;

    /** 작성 방향 */
    @Schema(description = "작성 방향과 규칙")
    @Size(max = 2000)
    private String rules;

    /** 제외 표현 */
    @Schema(description = "사용하지 않을 표현")
    @Size(max = 1000)
    private String exclusions;

    /** 유형별 템플릿 */
    @Schema(description = "문서 유형별 같은 유형의 본인 템플릿 ID")
    private Map<TemplateDocumentType, @NotNull @Positive Long> templates = Map.of();

    /** 선호 레퍼런스 */
    @Schema(description = "중복 없는 본인 레퍼런스 ID")
    private List<@NotNull @Positive Long> references = List.of();
}
