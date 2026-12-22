package com.moon.catchup.controller.template.dto;

import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 저장하지 않은 유형 후보와 편집기용 배치를 전달한다. */
@Getter
@Schema(description = "레퍼런스 기반 템플릿 미리보기")
public final class ReferenceTemplateResponse {
    @Schema(description = "추천 순서의 문서 유형")
    private final List<TemplateDocumentType> candidates;
    @Schema(description = "빈 블록과 서식. 자기소개서는 페이지와 블록을 문항과 문단으로 변환")
    private final GridTemplateStructureResponse structure;
    @Schema(description = "작성 규칙, 문체, 참조 ID와 linkOnly 설정")
    private final Map<String, Object> global;

    /** @param proposal 검증한 빈 편집 구조 */
    private ReferenceTemplateResponse(ReferenceTemplateVo proposal) {
        this.candidates = proposal.getCandidates();
        this.structure = GridTemplateStructureResponse.from(GridTemplateStructureVo.of(proposal.getPages()));
        this.global = proposal.getGlobal();
    }

    /** @param proposal 검증한 제안
     * @return 편집기용 응답 */
    public static ReferenceTemplateResponse from(ReferenceTemplateVo proposal) {
        return new ReferenceTemplateResponse(proposal);
    }
}
