package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.CoverLetterPageVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 자기소개서 문항과 문단별 작성 설정을 전달한다. */
@Getter
@Schema(description = "자기소개서 문항 작성 설정")
public final class CoverLetterPageResponse {
    /** 1부터 시작하는 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "1부터 시작하는 페이지 번호", requiredMode = Schema.RequiredMode.REQUIRED)
    private final int pageNumber;

    /** 문항 내용. 저장된 값이 없으면 null */
    @Schema(description = "문항 내용. 저장된 값이 없으면 null", nullable = true)
    private final String question;

    /** 문항의 소재. 저장된 값이 없으면 null */
    @Schema(description = "문항의 소재. 저장된 값이 없으면 null", nullable = true)
    private final GuidMaterialsResponse materials;

    /** 문항 전체 작성 지침. 저장된 값이 없으면 null */
    @Schema(description = "문항 전체 작성 지침. 저장된 값이 없으면 null", nullable = true)
    private final String guidelines;

    /** 저장 순서의 문단별 작성 지침 */
    @Schema(description = "저장 순서의 문단별 작성 지침", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<CoverLetterParagraphResponse> paragraphs;

    /**
     * 저장된 페이지 작성 정보를 순서대로 응답에 담는다.
     *
     * @param page 저장된 작성 페이지
     */
    private CoverLetterPageResponse(CoverLetterPageVo page) {
        GuidMaterialsVo materials = page.getMaterials();

        this.pageNumber = page.getPageNumber();
        this.question = page.getQuestion();
        this.materials = materials == null ? null : GuidMaterialsResponse.from(materials);
        this.guidelines = page.getGuidelines();
        this.paragraphs = page.getParagraphs().stream().map(CoverLetterParagraphResponse::from).toList();
    }

    /**
     * 저장된 페이지의 작성 설정 응답을 만든다.
     *
     * @param page 저장된 작성 페이지
     * @return 페이지별 작성 설정 응답
     */
    public static CoverLetterPageResponse from(CoverLetterPageVo page) {
        return new CoverLetterPageResponse(page);
    }
}
