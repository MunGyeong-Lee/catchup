package com.moon.catchup.domain.document;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/** 원본 이름과 MIME 유형을 이미지 바이트와 함께 전달한다. */
@Getter
public final class DocumentImageVo {
    private final String fileName;
    private final String contentType;
    private final byte[] bytes;

    private DocumentImageVo(String fileName, String contentType, byte[] bytes) {
        this.fileName = fileName;
        this.contentType = contentType;
        this.bytes = bytes;
    }

    /** 파일 이름에서 로컬 경로를 제거한다.
     * @param fileName 원본 파일 이름
     * @param contentType MIME 유형
     * @param bytes 원본 바이트
     * @return 전송할 이미지
     */
    public static DocumentImageVo of(String fileName, String contentType, byte[] bytes) {
        if (fileName == null || fileName.isBlank() || bytes.length == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        String path = fileName.replace('\\', '/');
        return new DocumentImageVo(path.substring(path.lastIndexOf('/') + 1), contentType, bytes.clone());
    }

    /** @return 내부 원본과 분리한 바이트 배열 */
    public byte[] getBytes() {
        return this.bytes.clone();
    }
}
