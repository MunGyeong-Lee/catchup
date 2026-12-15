package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.controller.template.dto.GridTemplateStructureResponse;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GuidVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 그리드형 가이드의 템플릿 복사본과 페이지별 작성 설정을 전달한다. */
@Getter
@Schema(description = "그리드형 가이드 상세")
public final class GridGuidDetailsResponse extends GuidDetailsResponse {
    /** 가이드에 저장된 템플릿 구조 */
    @JsonProperty("template_structure")
    @Schema(description = "가이드에 저장된 템플릿 구조", requiredMode = Schema.RequiredMode.REQUIRED)
    private final GridTemplateStructureResponse templateStructure;

    /** 저장 순서의 페이지별 작성 설정 */
    @Schema(description = "저장 순서의 페이지별 작성 설정", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<GridGuidPageResponse> pages;

    /** 페이지와 블록별 표 */
    @Schema(description = "저장 순서의 표. 미저장 시 빈 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<GuidTableResponse> tables;

    /** 빈 자리를 제외한 가이드 소유 이미지 */
    @Schema(description = "저장 순서의 PNG 사본 정보. 빈 이미지 자리는 제외", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<GuidImageResponse> images;

    /**
     * 저장된 템플릿 복사본과 페이지를 순서대로 응답에 담는다.
     *
     * @param guid 조회한 가이드
     * @param content 복원된 콘텐츠
     */
    private GridGuidDetailsResponse(GuidVo guid, GridGuidContentVo content) {
        super(guid);
        this.tables = content.getTables().stream().map(GuidTableResponse::from).toList();
        this.images = content.getImages().stream().map(GuidImageResponse::from).toList();
        this.templateStructure = GridTemplateStructureResponse.from(content.getTemplateStructure());
        this.pages = content.getPages().stream().map(GridGuidPageResponse::from).toList();
    }

    /**
     * 그리드형 가이드의 상세 응답을 만든다.
     *
     * @param guid 조회한 가이드
     * @param content 복원된 콘텐츠
     * @return 그리드형 가이드 상세 응답
     */
    public static GridGuidDetailsResponse from(GuidVo guid, GridGuidContentVo content) {
        return new GridGuidDetailsResponse(guid, content);
    }
}
