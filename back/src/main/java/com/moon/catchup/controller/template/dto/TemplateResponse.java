package com.moon.catchup.controller.template.dto;

import java.time.Instant;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateVo;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 템플릿 상세 조회의 공통 필드를 전달한다. */
@Getter
@Schema(description = "문서 유형별 템플릿 상세 조회 응답", discriminatorProperty = "document_type",
        oneOf = {GridTemplateResponse.class, ParagraphTemplateResponse.class},
        discriminatorMapping = {
                @DiscriminatorMapping(value = "RESUME", schema = GridTemplateResponse.class),
                @DiscriminatorMapping(value = "PORTFOLIO", schema = GridTemplateResponse.class),
                @DiscriminatorMapping(value = "CAREER_DESCRIPTION", schema = GridTemplateResponse.class),
                @DiscriminatorMapping(value = "COVER_LETTER", schema = ParagraphTemplateResponse.class)
        })
public abstract sealed class TemplateResponse
        permits GridTemplateResponse, ParagraphTemplateResponse {
    /** 템플릿 식별자 */
    @JsonProperty("template_id")
    @Schema(description = "템플릿 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final long templateId;

    /** 템플릿 제목 */
    @Schema(description = "템플릿 제목", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String title;

    /** 범위별 설정과 연결 상태 */
    @JsonProperty("writing_settings")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @Schema(description = "defaults는 템플릿 사본, overrides는 문서 설정, copies는 표현 참고 분석(linkOnly이면 이름과 분석 제외), "
            + "changed는 변경 ID, detached는 해제된 자료 표시명")
    private final Map<String, Object> writingSettings;

    /** 문서 유형 */
    @JsonProperty("document_type")
    @Schema(description = "문서 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    private final TemplateDocumentType documentType;

    /** 템플릿 등록 시각 */
    @JsonProperty("created_at")
    @Schema(description = "등록 시각 (UTC ISO 8601)", type = "string", format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Instant createdAt;

    /**
     * 저장된 템플릿의 공통 필드를 초기화한다.
     *
     * @param template 조회한 템플릿
     */
    protected TemplateResponse(TemplateVo template) {
        this.templateId = template.getTemplateId();
        this.title = template.getTitle();
        this.writingSettings = template.getWritingSettings();
        this.documentType = template.getDocumentType();
        this.createdAt = template.getCreatedAt();
    }

    /**
     * 조회용 VO를 문서 유형에 맞는 상세 응답으로 변환한다.
     *
     * @param template 조회한 템플릿
     * @return 문서 유형에 맞는 상세 응답
     */
    public static TemplateResponse from(TemplateVo template) {
        return switch (template.getStructure()) {
            case GridTemplateStructureVo structure -> GridTemplateResponse.from(template, structure);
            case ParagraphTemplateStructureVo structure -> ParagraphTemplateResponse.from(template, structure);
        };
    }
}
