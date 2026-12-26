package com.moon.catchup.controller.document.dto;

import java.util.UUID;

import com.moon.catchup.domain.document.DocumentAssetVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 문서 이미지 정보를 전달한다. */
@Getter
@Schema(description = "문서 이미지")
public final class DocumentAssetResponse {
    /** 이미지 식별자 */
    @Schema(description = "이미지 식별자")
    private final UUID assetId;

    /** 원본 파일 이름 */
    @Schema(description = "원본 파일 이름")
    private final String fileName;

    /** 이미지 MIME 유형 */
    @Schema(description = "이미지 MIME 유형")
    private final String contentType;

    /** 이미지 바이트 수 */
    @Schema(description = "이미지 바이트 수")
    private final long sizeBytes;

    private DocumentAssetResponse(DocumentAssetVo vo) {
        this.assetId = vo.getAssetId();
        this.fileName = vo.getFileName();
        this.contentType = vo.getContentType();
        this.sizeBytes = vo.getSizeBytes();
    }

    /** 문서 이미지 정보를 변환한다.
     * @param vo 조회 결과
     * @return 문서 이미지
     */
    public static DocumentAssetResponse from(DocumentAssetVo vo) {
        return new DocumentAssetResponse(vo);
    }
}
