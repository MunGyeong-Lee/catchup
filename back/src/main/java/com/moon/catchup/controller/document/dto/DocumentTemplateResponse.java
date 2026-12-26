package com.moon.catchup.controller.document.dto;

import java.time.Instant;
import java.util.Map;

import com.moon.catchup.domain.document.DocumentType;
import com.moon.catchup.domain.document.DocumentTemplateVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 자유배치 템플릿 조회 결과를 전달한다. */
@Getter
@Schema(description = "자유배치 템플릿 조회 응답")
public final class DocumentTemplateResponse {
    /** 템플릿 식별자 */
    @Schema(description = "템플릿 식별자")
    private final Long templateId;

    /** 템플릿 제목 */
    @Schema(description = "템플릿 제목")
    private final String title;

    /** 자기소개서를 제외한 문서 유형 */
    @Schema(description = "자기소개서를 제외한 문서 유형")
    private final DocumentType documentType;

    /** schemaVersion 1의 페이지와 블록 배열, A4 여백 안쪽 mm 좌표, 색상과 글꼴 및 빈 표 */
    @Schema(description = "schemaVersion 1의 페이지와 블록 배열, A4 여백 안쪽 mm 좌표, 색상과 글꼴 및 빈 표")
    private final Map<String, Object> structure;

    /** 수정·삭제 시 확인하는 버전 */
    @Schema(description = "수정·삭제 시 확인하는 버전")
    private final Long revision;

    /** 마지막 변경 시각 */
    @Schema(description = "마지막 변경 시각")
    private final Instant updatedAt;

    private DocumentTemplateResponse(DocumentTemplateVo vo) {
        this.templateId = vo.getTemplateId();
        this.title = vo.getTitle();
        this.documentType = vo.getDocumentType();
        this.structure = vo.getStructure();
        this.revision = vo.getRevision();
        this.updatedAt = vo.getUpdatedAt();
    }

    /** 조회한 템플릿을 변환한다.
     * @param vo 소유권을 확인한 템플릿
     * @return 템플릿 응답 */
    public static DocumentTemplateResponse from(DocumentTemplateVo vo) {
        return new DocumentTemplateResponse(vo);
    }
}
