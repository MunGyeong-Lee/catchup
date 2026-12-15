package com.moon.catchup.controller.export;

import java.io.IOException;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.service.export.DocumentExportResult;
import com.moon.catchup.service.export.DocumentExportService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 저장 문서 다운로드 요청을 처리하고 전송이 끝나면 결과 파일을 정리한다. */
@RestController
@RequiredArgsConstructor
public class DocumentExportController implements DocumentExportDocs {
    private final DocumentExportService documentExportService;

    /** 저장 문서 다운로드 */
    @Override
    @GetMapping("/api/documents/{documentId}/download")
    public void download(@PathVariable long documentId, @RequestParam String format, HttpServletResponse response)
            throws IOException {
        if (documentId < 1) throw new ApiException(ErrorCode.INVALID_REQUEST);
        DocumentExportFormat exportFormat;
        try {
            exportFormat = DocumentExportFormat.parse(format);
        } catch (IllegalArgumentException failure) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        try (DocumentExportResult result = this.documentExportService.createDownload(documentId, exportFormat)) {
            DocumentFileResponse.write(result, response);
        }
    }
}
