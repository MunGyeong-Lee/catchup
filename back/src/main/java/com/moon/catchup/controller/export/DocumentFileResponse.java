package com.moon.catchup.controller.export;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.moon.catchup.domain.export.DocumentOverflowVo;
import com.moon.catchup.service.export.DocumentExportResult;
import jakarta.servlet.http.HttpServletResponse;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;

/** 완성된 파일의 실제 포장 형식과 저장 제목으로 다운로드 응답을 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DocumentFileResponse {
    // UTF-8 4바이트 문자와 확장자를 포함해 파일명 한 요소를 255바이트 이내로 유지한다.
    private static final int MAX_STEM_CODE_POINTS = 60;

    /**
     * 경로 구분자와 제어 문자를 제거한 UTF-8 파일명으로 결과를 전송한다.
     *
     * @param result 호출자가 닫을 변환 결과
     * @param response 서블릿 컨테이너가 관리하는 응답
     * @throws IOException 크기 조회나 전송에 실패한 경우
     */
    public static void write(DocumentExportResult result, HttpServletResponse response) throws IOException {
        String title = result.getTitle();
        int length = Math.min(title.codePointCount(0, title.length()), MAX_STEM_CODE_POINTS);
        String stem = title.substring(0, title.offsetByCodePoints(0, length))
                .replaceAll("[\\p{Cc}\\p{Cf}\\\\/<>:\"|?*]", "_")
                .replaceAll("^[. ]+|[. ]+$", "");
        String filename = (stem.isEmpty() ? "document" : stem) + result.getExtension();
        ContentDisposition disposition = ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build();
        if (!result.getOverflowList().isEmpty()) {
            response.setHeader(DocumentOverflowVo.HEADER, DocumentOverflowVo.toHeader(result.getOverflowList()));
        }
        response.setContentLengthLong(result.getContentLength());
        response.setContentType(result.getContentType());
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Content-Security-Policy", "default-src 'none'");
        result.writeFileTo(0, response.getOutputStream());
    }
}
