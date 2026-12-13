package com.moon.catchup.service.export;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;

/** 문서 변환 입력을 요청 소유 임시 파일에 기록하는 렌더러 계약이다. */
@FunctionalInterface
public interface DocumentExportRenderer {
    /**
     * 입력 순서대로 문서를 변환하고 지정된 임시 파일을 채운다.
     *
     * <p>PDF와 DOCX는 첫 파일에 전체 문서를 기록한다. JPG는 각 페이지를 동일한 인덱스의 파일에 기록한다.
     * 대상 파일은 {@link DocumentExportResult#render}가 정리한다. 렌더러는 반환하거나 예외를 던지기 전에
     * 자신이 열었던 스트림과 변환 중간 자원을 정리한다.
     *
     * @param input 변환할 문서
     * @param format 출력 형식
     * @param outputFileList 순서대로 채울 기존 임시 파일 경로
     * @throws IOException 변환 또는 파일 기록에 실패한 경우
     */
    public void render(DocumentExportInputVo input, DocumentExportFormat format, List<Path> outputFileList)
            throws IOException;
}
