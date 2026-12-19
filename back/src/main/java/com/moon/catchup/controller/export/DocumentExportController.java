package com.moon.catchup.controller.export;

import java.io.IOException;
import java.util.List;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.export.dto.DocumentExportRequest;
import com.moon.catchup.controller.guid.dto.GuidBodyUpdateRequest;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportOptionsVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import com.moon.catchup.service.export.DocumentExportResult;
import com.moon.catchup.service.export.DocumentExportService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    /** 미저장 본문 미리보기 및 선택 페이지 다운로드 */
    @Override
    @PostMapping("/api/documents/{documentId}/export")
    public void export(@PathVariable long documentId, @Valid @RequestBody DocumentExportRequest req,
                       HttpServletResponse response) throws IOException {
        if (documentId < 1) throw new ApiException(ErrorCode.INVALID_REQUEST);
        List<GuidBodyUpdateRequest> bodyList = req.getBodies() == null ? List.of() : req.getBodies();
        boolean paragraph = !bodyList.isEmpty() && bodyList.getFirst().getParagraphId() != null;
        if (bodyList.stream().anyMatch(body -> (body.getParagraphId() != null) != paragraph)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        List<GuidBodyVo> overrides = bodyList.stream().map(body -> GuidBodyVo.of(body.getPageNumber(),
                paragraph ? body.getParagraphId() : body.getBlockId(), body.getContent())).toList();
        DocumentExportOptionsVo options = DocumentExportOptionsVo.of(DocumentExportFormat.parse(req.getFormat()),
                Boolean.TRUE.equals(req.getPreview()), req.getPages(), req.getDpi() == null ? 150 : req.getDpi(),
                req.getFilename(), paragraph, overrides, GuidDesignVo.of(req.getDesigns()));
        try (DocumentExportResult result = this.documentExportService.createExport(documentId, options)) {
            DocumentFileResponse.write(result, response);
        }
    }
}
