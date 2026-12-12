package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.CoverLetterParagraphVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 자기소개서 문단 식별자와 작성 지침을 전달한다. */
@Getter
@Schema(description = "자기소개서 문단 식별자와 작성 지침")
public final class CoverLetterParagraphResponse {
    /** 문단 식별자 */
    @JsonProperty("paragraph_id")
    @Schema(description = "문단 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final int paragraphId;

    /** 문단의 작성 지침. 저장된 빈 문자열을 그대로 반환 */
    @Schema(description = "문단의 작성 지침. 저장된 빈 문자열을 그대로 반환", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String guidelines;

    /**
     * 저장된 값을 응답 필드에 담는다.
     *
     * @param vo 저장된 작성 정보
     */
    private CoverLetterParagraphResponse(CoverLetterParagraphVo vo) {
        this.paragraphId = vo.getParagraphId();
        this.guidelines = vo.getGuidelines();
    }

    /**
     * 저장된 작성 정보로 응답을 만든다.
     *
     * @param vo 저장된 작성 정보
     * @return 변환한 응답
     */
    public static CoverLetterParagraphResponse from(CoverLetterParagraphVo vo) {
        return new CoverLetterParagraphResponse(vo);
    }
}
