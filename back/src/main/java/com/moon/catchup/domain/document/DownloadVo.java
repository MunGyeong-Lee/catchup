package com.moon.catchup.domain.document;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lombok.Getter;

/** 전송 후 닫으면 임시 출력 파일을 삭제한다. */
@Getter
public final class DownloadVo implements AutoCloseable {
    private final String title;
    private final String extension;
    private final Path path;

    private DownloadVo(String title, String extension, Path path) {
        this.title = title;
        this.extension = extension;
        this.path = path;
    }

    /**
     * @param title 저장 제목
     * @param extension 실제 포장 형식
     * @param path 변환이 끝난 파일
     * @return 호출자가 닫을 다운로드
     */
    public static DownloadVo of(String title, String extension, Path path) {
        return new DownloadVo(title, extension, path);
    }

    /** @throws IOException 임시 파일 삭제 실패 */
    @Override
    public void close() throws IOException {
        Files.deleteIfExists(this.path);
    }
}
