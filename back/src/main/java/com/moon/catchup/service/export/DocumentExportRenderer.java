package com.moon.catchup.service.export;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;

/** 문서 변환 입력을 요청 소유 임시 파일에 기록하는 렌더러 계약이다. */
@FunctionalInterface
public interface DocumentExportRenderer {
    /** 결과 파일의 포장 방식을 나타낸다. */
    public enum Packaging {
        SINGLE_FILE,
        ZIP
    }

    /**
     * 입력 순서대로 문서를 변환하고 지정된 임시 파일을 채운다.
     *
     * <p>첫 파일에 전체 문서를 기록한다. JPG의 파일 포장 방식은 {@link #renderFile}에서 확인할 수 있다.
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

    /**
     * 전체 문서를 단일 결과 파일에 기록하고 포장 방식을 반환한다.
     *
     * <p>JPG는 실제 렌더링된 페이지가 여러 장이면 ZIP으로 기록한다. 렌더러가
     * 포장 방식을 결정한 뒤 반환하며, 대상 파일의 정리는 호출자가 맡는다.
     *
     * @param input 변환할 문서
     * @param format 출력 형식
     * @param outputFile 요청에서 할당한 임시 파일
     * @return 결과 파일의 포장 방식
     * @throws IOException 변환 또는 파일 기록에 실패한 경우
     */
    public default Packaging renderFile(DocumentExportInputVo input, DocumentExportFormat format, Path outputFile)
            throws IOException {
        this.render(input, format, List.of(outputFile));
        return Packaging.SINGLE_FILE;
    }
}
