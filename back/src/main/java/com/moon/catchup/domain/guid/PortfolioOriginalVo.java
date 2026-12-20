package com.moon.catchup.domain.guid;

import lombok.Getter;

/** 가이드가 보존한 원본의 다운로드에 필요한 내용만 전달한다. */
@Getter
public final class PortfolioOriginalVo {
    private final String fileName;
    private final String contentType;
    private final byte[] bytes;

    /**
     * 원본 콘텐츠와 파일명, 형식을 복사한다.
     * @param entity 소유 가이드를 확인한 첨부
     */
    private PortfolioOriginalVo(PortfolioReferenceEntity entity) {
        this.fileName = entity.getFileName();
        this.contentType = entity.getContentType();
        this.bytes = entity.getOriginal();
    }

    /**
     * 원본 다운로드에 필요한 정보로 변환한다.
     * @param entity 첨부 원본
     * @return 원본 정보
     */
    public static PortfolioOriginalVo from(PortfolioReferenceEntity entity) {
        return new PortfolioOriginalVo(entity);
    }

    /**
     * 원본을 외부에서 변경하지 못하도록 복사한다.
     * @return 원본 사본
     */
    public byte[] getBytes() {
        return this.bytes.clone();
    }
}
