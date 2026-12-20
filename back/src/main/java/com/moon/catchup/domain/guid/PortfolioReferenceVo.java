package com.moon.catchup.domain.guid;

import java.util.UUID;

import lombok.Getter;

/** 원본 데이터 없이 목록과 업로드 결과에 필요한 첨부 메타데이터를 담는다. */
@Getter
public final class PortfolioReferenceVo {
    private final UUID referenceId;
    private final String fileName;
    private final String contentType;
    private final int byteSize;

    /**
     * 목록 쿼리가 선택한 첨부 정보만 초기화한다.
     * @param referenceId 첨부 식별자
     * @param fileName 원본 파일명
     * @param contentType 원본 MIME 형식
     * @param byteSize 원본 바이트 수
     */
    private PortfolioReferenceVo(UUID referenceId, String fileName, String contentType, int byteSize) {
        this.referenceId = referenceId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.byteSize = byteSize;
    }

    /**
     * 새로 등록한 첨부의 메타데이터를 읽는다.
     * @param entity 등록한 첨부
     */
    private PortfolioReferenceVo(PortfolioReferenceEntity entity) {
        this.referenceId = entity.getReferenceId();
        this.fileName = entity.getFileName();
        this.contentType = entity.getContentType();
        this.byteSize = entity.getByteSize();
    }

    /**
     * 등록한 첨부를 응답에 필요한 정보로 변환한다.
     * @param entity 저장한 첨부
     * @return 첨부의 메타데이터
     */
    public static PortfolioReferenceVo from(PortfolioReferenceEntity entity) {
        return new PortfolioReferenceVo(entity);
    }
}
