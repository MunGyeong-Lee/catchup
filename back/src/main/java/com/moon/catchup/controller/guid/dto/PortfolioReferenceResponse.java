package com.moon.catchup.controller.guid.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.PortfolioReferenceVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 저장한 포트폴리오 레퍼런스의 버전과 원본 정보를 전달한다. */
@Getter
@Schema(description = "포트폴리오 디자인 레퍼런스")
public final class PortfolioReferenceResponse {
    @JsonProperty("reference_id")
    @Schema(description = "교체 시 새로 발급되는 첨부 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final UUID referenceId;

    @JsonProperty("file_name")
    @Schema(description = "원본 파일명", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String fileName;

    @JsonProperty("content_type")
    @Schema(description = "원본 MIME 형식", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String contentType;

    @JsonProperty("byte_size")
    @Schema(description = "원본 바이트 수", requiredMode = Schema.RequiredMode.REQUIRED)
    private final int byteSize;

    /**
     * 첨부 정보에서 응답 필드를 읽는다.
     * @param vo 저장한 첨부 정보
     */
    private PortfolioReferenceResponse(PortfolioReferenceVo vo) {
        this.referenceId = vo.getReferenceId();
        this.fileName = vo.getFileName();
        this.contentType = vo.getContentType();
        this.byteSize = vo.getByteSize();
    }

    /**
     * 첨부 정보를 응답으로 변환한다.
     * @param vo 저장한 첨부 정보
     * @return 첨부 응답
     */
    public static PortfolioReferenceResponse from(PortfolioReferenceVo vo) {
        return new PortfolioReferenceResponse(vo);
    }
}
