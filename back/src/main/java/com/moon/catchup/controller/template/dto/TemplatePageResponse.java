package com.moon.catchup.controller.template.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.common.http.PageResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 템플릿 목록과 페이지 정보를 전달한다. */
@Getter
@Schema(description = "템플릿 목록 페이지")
public final class TemplatePageResponse {
    /** 현재 페이지의 템플릿 목록 */
    @Schema(description = "현재 페이지의 템플릿 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<TemplateListResponse> items;

    /** 1부터 시작하는 현재 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "현재 페이지 번호", minimum = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private final int pageNumber;

    /** 페이지당 항목 수 */
    @JsonProperty("page_size")
    @Schema(description = "페이지당 항목 수", minimum = "1", maximum = "100",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private final int pageSize;

    /** 전체 페이지 수 */
    @JsonProperty("total_pages")
    @Schema(description = "전체 페이지 수", requiredMode = Schema.RequiredMode.REQUIRED)
    private final int totalPages;

    /** 전체 템플릿 수 */
    @JsonProperty("total_elements")
    @Schema(description = "전체 템플릿 수", requiredMode = Schema.RequiredMode.REQUIRED)
    private final long totalElements;

    /**
     * 공통 페이지에서 템플릿 목록과 페이지 정보를 초기화한다.
     *
     * @param page 목록 항목과 페이지 정보를 담은 공통 페이지
     */
    private TemplatePageResponse(PageResponse<TemplateListResponse> page) {
        this.items = page.getItems();
        this.pageNumber = page.getPageNumber();
        this.pageSize = page.getPageSize();
        this.totalPages = page.getTotalPages();
        this.totalElements = page.getTotalElements();
    }

    /**
     * 공통 페이지의 값으로 템플릿 목록 응답을 구성한다.
     *
     * @param page 목록 항목과 페이지 정보를 담은 공통 페이지
     * @return 템플릿 목록 응답
     */
    public static TemplatePageResponse from(PageResponse<TemplateListResponse> page) {
        return new TemplatePageResponse(page);
    }
}
