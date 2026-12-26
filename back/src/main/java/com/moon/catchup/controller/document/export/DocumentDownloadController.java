package com.moon.catchup.controller.document.export;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import com.moon.catchup.domain.document.DownloadVo;
import com.moon.catchup.service.document.export.DocumentDownloadService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 저장된 문서의 출력 결과를 첨부 파일로 반환한다. */
@RestController
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocumentDownloadController implements DocumentDownloadDocs {
    private final DocumentDownloadService documentDownloadService;

    /** 저장 문서 내려받기 */
    @Override
    @GetMapping("/api/documents/{documentId}/exports")
    public void download(@PathVariable long documentId, @RequestParam long revision, @RequestParam String format,
                         HttpServletResponse response) throws IOException {
        try (DownloadVo file = this.documentDownloadService.createDownload(documentId, revision, format)) {
            String title = file.getTitle();
            int length = Math.min(60, title.codePointCount(0, title.length()));
            String stem = title.substring(0, title.offsetByCodePoints(0, length))
                    .replaceAll("[\\p{Cc}\\p{Cf}\\\\/<>:\"|?*]", "_").replaceAll("^[. ]+|[. ]+$", "");
            String name = (stem.isEmpty() ? "document" : stem) + "." + file.getExtension();
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setContentType("png".equals(file.getExtension()) ? "image/png" : "application/" + file.getExtension());
            response.setContentLengthLong(Files.size(file.getPath()));
            Files.copy(file.getPath(), response.getOutputStream());
        }
    }
}
