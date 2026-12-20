package com.moon.catchup.controller.guid;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.PortfolioReferenceResponse;
import com.moon.catchup.domain.guid.PortfolioOriginalVo;
import com.moon.catchup.service.guid.PortfolioReferenceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 포트폴리오 가이드의 레퍼런스 업로드와 원본 관리를 처리한다. */
@RestController
@RequestMapping("/api/documents/{documentId}/references")
@RequiredArgsConstructor
public class PortfolioReferenceController implements PortfolioReferenceDocs {
    private final PortfolioReferenceService portfolioReferenceService;

    /** 레퍼런스 목록 조회 */
    @Override
    @GetMapping
    public ResponseVo getReferences(@PathVariable long documentId) {
        return ResponseVo.buildResponse(this.portfolioReferenceService.getReferences(documentId).stream()
                .map(PortfolioReferenceResponse::from).toList());
    }

    /** 레퍼런스 원본 다운로드 */
    @Override
    @GetMapping("/{referenceId}")
    public ResponseEntity<byte[]> getOriginal(@PathVariable long documentId, @PathVariable UUID referenceId) {
        PortfolioOriginalVo original = this.portfolioReferenceService.getOriginal(documentId, referenceId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(original.getFileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(original.getContentType())).body(original.getBytes());
    }

    /** 레퍼런스 등록 */
    @Override
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseVo createReference(@PathVariable long documentId, @RequestPart("file") MultipartFile file) {
        return this.saveFile(documentId, null, file);
    }

    /** 레퍼런스 교체 */
    @Override
    @PutMapping(path = "/{referenceId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseVo updateReference(@PathVariable long documentId, @PathVariable UUID referenceId,
                                      @RequestPart("file") MultipartFile file) {
        return this.saveFile(documentId, referenceId, file);
    }

    /** 레퍼런스 삭제 */
    @Override
    @DeleteMapping("/{referenceId}")
    public ResponseVo deleteReference(@PathVariable long documentId, @PathVariable UUID referenceId) {
        this.portfolioReferenceService.deleteReference(documentId, referenceId);
        return ResponseVo.buildResponse();
    }

    /**
     * 업로드한 원본을 전달하고 저장 결과를 공통 응답으로 변환한다.
     * @param documentId 가이드 식별자
     * @param referenceId 교체할 첨부 식별자. 등록은 null
     * @param file 업로드한 원본
     * @return 첨부 등록 결과
     */
    private ResponseVo saveFile(long documentId, UUID referenceId, MultipartFile file) {
        try {
            return ResponseVo.buildResponse(PortfolioReferenceResponse.from(this.portfolioReferenceService
                    .saveReference(documentId, referenceId, file.getOriginalFilename(), file.getBytes())));
        } catch (IOException failure) {
            throw new ApiException(ErrorCode.ATTACHMENT_STORAGE_UNAVAILABLE, failure);
        }
    }
}
