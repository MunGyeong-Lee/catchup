package com.moon.catchup.controller.document.dto;

import java.time.Instant;

import com.moon.catchup.domain.document.DocumentSummaryVo;
import com.moon.catchup.domain.document.DocumentType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 문서 목록 항목 정보를 전달한다. */
@Getter
@Schema(description = "문서 목록 항목")
public final class DocumentSummaryResponse {
    /** 문서 식별자 */
    @Schema(description = "문서 식별자")
    private final Long documentId;

    /** 문서 제목 */
    @Schema(description = "문서 제목")
    private final String title;

    /** 문서 유형 */
    @Schema(description = "문서 유형")
    private final DocumentType documentType;

    /** 템플릿 출처, null이면 연결 해제 */
    @Schema(description = "템플릿 출처, null이면 연결 해제")
    private final Long templateId;

    /** 저장 기준 버전 */
    @Schema(description = "저장 기준 버전")
    private final Long revision;

    /** 최근 수정 시각 */
    @Schema(description = "최근 수정 시각")
    private final Instant updatedAt;

    private DocumentSummaryResponse(DocumentSummaryVo vo) {
        this.documentId = vo.getDocumentId();
        this.title = vo.getTitle();
        this.documentType = vo.getDocumentType();
        this.templateId = vo.getTemplateId();
        this.revision = vo.getRevision();
        this.updatedAt = vo.getUpdatedAt();
    }

    /** 문서 목록 항목 정보를 변환한다.
     * @param vo 조회 결과
     * @return 문서 목록 항목
     */
    public static DocumentSummaryResponse from(DocumentSummaryVo vo) {
        return new DocumentSummaryResponse(vo);
    }
}
