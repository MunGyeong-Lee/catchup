package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.controller.template.dto.ParagraphTemplateStructureResponse;
import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.GuidVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 자기소개서 가이드의 템플릿 복사본과 페이지별 작성 설정을 전달한다. */
@Getter
@Schema(description = "자기소개서 가이드 상세")
public final class CoverLetterGuidDetailsResponse extends GuidDetailsResponse {
    /** 가이드에 저장된 템플릿 구조 */
    @JsonProperty("template_structure")
    @Schema(description = "가이드에 저장된 템플릿 구조", requiredMode = Schema.RequiredMode.REQUIRED)
    private final ParagraphTemplateStructureResponse templateStructure;

    /** 저장 순서의 페이지별 작성 설정 */
    @Schema(description = "저장 순서의 페이지별 작성 설정", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<CoverLetterPageResponse> pages;

    /**
     * 저장된 템플릿 복사본과 페이지를 순서대로 응답에 담는다.
     *
     * @param guid 조회한 가이드
     * @param content 복원된 콘텐츠
     */
    private CoverLetterGuidDetailsResponse(GuidVo guid, CoverLetterGuidContentVo content) {
        super(guid);
        this.templateStructure = ParagraphTemplateStructureResponse.from(content.getTemplateStructure());
        this.pages = content.getPages().stream().map(CoverLetterPageResponse::from).toList();
    }

    /**
     * 자기소개서 가이드의 상세 응답을 만든다.
     *
     * @param guid 조회한 가이드
     * @param content 복원된 콘텐츠
     * @return 자기소개서 가이드 상세 응답
     */
    public static CoverLetterGuidDetailsResponse from(GuidVo guid, CoverLetterGuidContentVo content) {
        return new CoverLetterGuidDetailsResponse(guid, content);
    }
}
