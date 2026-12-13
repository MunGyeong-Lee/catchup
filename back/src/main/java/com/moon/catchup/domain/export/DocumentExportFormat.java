package com.moon.catchup.domain.export;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 지원하는 변환 형식과 개별 파일의 콘텐츠 유형 및 확장자를 정의한다. */
@Getter
@RequiredArgsConstructor
public enum DocumentExportFormat {
    PDF("application/pdf", ".pdf"),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx"),
    JPG("image/jpeg", ".jpg");

    private final String contentType;
    private final String extension;

    /**
     * 대소문자와 공백을 그대로 비교하여 요청 형식을 해석한다.
     *
     * @param format 요청에 포함된 원문 형식 값
     * @return 지원하는 변환 형식
     * @throws IllegalArgumentException 값이 누락되거나 PDF, DOCX, JPG에 해당하지 않는 경우
     */
    public static DocumentExportFormat parse(String format) {
        if (format == null) {
            throw new IllegalArgumentException("Document export format is required");
        }
        return DocumentExportFormat.valueOf(format);
    }
}
