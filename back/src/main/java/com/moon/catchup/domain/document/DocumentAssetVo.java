package com.moon.catchup.domain.document;

import java.util.UUID;

import lombok.Getter;

/** 문서 이미지 정보를 보관한다. */
@Getter
public final class DocumentAssetVo {
    private final UUID assetId;
    private final String fileName;
    private final String contentType;
    private final long sizeBytes;

    private DocumentAssetVo(DocumentAssetEntity entity) {
        this.assetId = entity.getId();
        this.fileName = entity.getFileName();
        this.contentType = entity.getContentType();
        this.sizeBytes = entity.getSizeBytes();
    }

    /** 문서 이미지 정보를 변환한다.
     * @param entity 저장된 엔티티
     * @return 문서 이미지
     */
    public static DocumentAssetVo from(DocumentAssetEntity entity) {
        return new DocumentAssetVo(entity);
    }
}
