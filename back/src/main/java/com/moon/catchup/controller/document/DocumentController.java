package com.moon.catchup.controller.document;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.document.dto.DocumentAssetResponse;
import com.moon.catchup.controller.document.dto.DocumentCreateRequest;
import com.moon.catchup.controller.document.dto.DocumentResponse;
import com.moon.catchup.controller.document.dto.DocumentSaveRequest;
import com.moon.catchup.controller.document.dto.DocumentSummaryResponse;
import com.moon.catchup.domain.document.DocumentEditVo;
import com.moon.catchup.domain.document.DocumentImageVo;
import com.moon.catchup.service.document.DocumentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

/** 문서 요청과 이미지 파트를 내부 편집 정보로 변환한다. */
@RestController
@RequestMapping("/api/documents")
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocumentController implements DocumentDocs {
    private final DocumentService documentService;

    /** 문서 목록 조회 */
    @GetMapping
    @Override
    public ResponseVo getList(@RequestParam(name = "page_number", defaultValue = "1") int pageNumber,
            @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
            @RequestParam(name = "order_by", required = false) String orderBy) {
        return ResponseVo.buildResponse(PageResponse.from(this.documentService.getList(pageNumber, pageSize, orderBy)
                .map(DocumentSummaryResponse::from)));
    }

    /** 문서 상세 조회 */
    @GetMapping("/{documentId}")
    @Override
    public ResponseVo get(@PathVariable Long documentId) {
        return ResponseVo.buildResponse(DocumentResponse.from(this.documentService.get(documentId)));
    }

    /** 문서 삭제 */
    @DeleteMapping("/{documentId}")
    @Override
    public ResponseVo delete(@PathVariable Long documentId,
            @RequestParam Long revision) {
        this.documentService.delete(documentId, revision);
        return ResponseVo.buildResponse();
    }

    /** 문서 이미지 등록 */
    @PostMapping(path = "/{documentId}/assets", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Override
    public ResponseVo createAsset(@PathVariable Long documentId,
            @RequestPart("file") MultipartFile file) {
        return ResponseVo.buildResponse(DocumentAssetResponse.from(this.documentService.createAsset(documentId, image(file))));
    }

    /** 문서 이미지 조회 */
    @GetMapping("/{documentId}/assets/{assetId}")
    @Override
    public ResponseEntity<byte[]> getAsset(@PathVariable Long documentId,
            @PathVariable UUID assetId) {
        DocumentImageVo image = this.documentService.getAsset(documentId, assetId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(image.getContentType())).body(image.getBytes());
    }

    /** 문서 이미지 삭제 */
    @DeleteMapping("/{documentId}/assets/{assetId}")
    @Override
    public ResponseVo deleteAsset(@PathVariable Long documentId,
            @PathVariable UUID assetId) {
        this.documentService.deleteAsset(documentId, assetId);
        return ResponseVo.buildResponse();
    }

    /** 문서 등록 (JSON 요청) */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Override
    public ResponseVo create(@Valid @RequestBody DocumentCreateRequest req) {
        DocumentEditVo edit = DocumentEditVo.of(req.getTitle(), req.getTemplateId(), req.getContent(), req.getSourceIds());
        return ResponseVo.buildResponse(DocumentResponse.from(this.documentService.create(
                req.getDocumentType(), edit, Map.of())));
    }

    /** 문서 등록 (이미지 포함) */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Override
    public ResponseVo createWithImages(@Valid @RequestPart("document") DocumentCreateRequest req,
            MultipartHttpServletRequest request) {
        DocumentEditVo edit = DocumentEditVo.of(req.getTitle(), req.getTemplateId(), req.getContent(), req.getSourceIds());
        return ResponseVo.buildResponse(DocumentResponse.from(this.documentService.create(
                req.getDocumentType(), edit, images(request))));
    }

    /** 문서 수정 (JSON 요청) */
    @PutMapping(path = "/{documentId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Override
    public ResponseVo update(@PathVariable Long documentId,
            @Valid @RequestBody DocumentSaveRequest req) {
        DocumentEditVo edit = DocumentEditVo.of(req.getTitle(), req.getTemplateId(), req.getContent(), req.getSourceIds());
        return ResponseVo.buildResponse(DocumentResponse.from(this.documentService.update(
                documentId, req.getRevision(), edit, Map.of())));
    }

    /** 문서 수정 (이미지 포함) */
    @PutMapping(path = "/{documentId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Override
    public ResponseVo updateWithImages(@PathVariable Long documentId,
            @Valid @RequestPart("document") DocumentSaveRequest req,
            MultipartHttpServletRequest request) {
        DocumentEditVo edit = DocumentEditVo.of(req.getTitle(), req.getTemplateId(), req.getContent(), req.getSourceIds());
        return ResponseVo.buildResponse(DocumentResponse.from(this.documentService.update(
                documentId, req.getRevision(), edit, images(request))));
    }

    /** 문서 독립 복사 (JSON 요청) */
    @PostMapping(path = "/{documentId}/copies", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Override
    public ResponseVo copy(@PathVariable Long documentId,
            @Valid @RequestBody DocumentSaveRequest req) {
        DocumentEditVo edit = DocumentEditVo.of(req.getTitle(), req.getTemplateId(), req.getContent(), req.getSourceIds());
        return ResponseVo.buildResponse(DocumentResponse.from(this.documentService.copy(
                documentId, req.getRevision(), edit, Map.of())));
    }

    /** 문서 독립 복사 (이미지 포함) */
    @PostMapping(path = "/{documentId}/copies", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Override
    public ResponseVo copyWithImages(@PathVariable Long documentId,
            @Valid @RequestPart("document") DocumentSaveRequest req,
            MultipartHttpServletRequest request) {
        DocumentEditVo edit = DocumentEditVo.of(req.getTitle(), req.getTemplateId(), req.getContent(), req.getSourceIds());
        return ResponseVo.buildResponse(DocumentResponse.from(this.documentService.copy(
                documentId, req.getRevision(), edit, images(request))));
    }

    private static Map<UUID, DocumentImageVo> images(MultipartHttpServletRequest request) {
        Map<UUID, DocumentImageVo> images = new HashMap<>();
        request.getMultiFileMap().forEach((name, files) -> {
            if (files.size() != 1) throw new ApiException(ErrorCode.VALIDATION_FAILED);
            if ("document".equals(name)) return;
            try {
                UUID id = UUID.fromString(name);
                if (!id.toString().equalsIgnoreCase(name) || images.put(id, image(files.getFirst())) != null) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED);
                }
            } catch (IllegalArgumentException exception) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, exception);
            }
        });
        return images;
    }

    private static DocumentImageVo image(MultipartFile file) {
        try {
            return DocumentImageVo.of(file.getOriginalFilename(), file.getContentType(), file.getBytes());
        } catch (IOException exception) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, exception);
        }
    }
}
