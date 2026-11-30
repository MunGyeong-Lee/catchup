package com.moon.catchup.controller.template.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateSummaryVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 템플릿 목록의 한 항목을 전달한다. */
@Getter
@Schema(description = "템플릿 목록 요약")
public final class TemplateListResponse {
    /** 템플릿 식별자 */
    @JsonProperty("template_id")
    @Schema(description = "템플릿 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final long templateId;

    /** 템플릿 제목 */
    @Schema(description = "템플릿 제목", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String title;

    /** 템플릿의 문서 유형 */
    @JsonProperty("document_type")
    @Schema(description = "문서 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    private final TemplateDocumentType documentType;

    /** 템플릿 등록 시각 */
    @JsonProperty("created_at")
    @Schema(description = "등록 시각 (UTC ISO 8601)", type = "string", format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Instant createdAt;

    /**
     * 조회용 템플릿 요약에서 응답 필드를 초기화한다.
     *
     * @param templateSummary 조회한 템플릿 요약
     */
    private TemplateListResponse(TemplateSummaryVo templateSummary) {
        this.templateId = templateSummary.getTemplateId();
        this.title = templateSummary.getTitle();
        this.documentType = templateSummary.getDocumentType();
        this.createdAt = templateSummary.getCreatedAt();
    }

    /**
     * 조회용 템플릿 요약을 목록 응답으로 변환한다.
     *
     * @param templateSummary 조회한 템플릿 요약
     * @return 응답에 표시할 목록 항목
     */
    public static TemplateListResponse from(TemplateSummaryVo templateSummary) {
        return new TemplateListResponse(templateSummary);
    }
}
