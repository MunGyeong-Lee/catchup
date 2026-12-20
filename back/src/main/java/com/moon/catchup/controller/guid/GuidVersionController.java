package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidDetailsResponse;
import com.moon.catchup.controller.guid.dto.GuidVersionResponse;
import com.moon.catchup.controller.guid.dto.GuidVersionRestoreRequest;
import com.moon.catchup.service.guid.GuidVersionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 가이드별 버전 조회와 복원을 처리한다. */
@RestController
@RequestMapping("/api/documents/{documentId}/versions")
@RequiredArgsConstructor
public class GuidVersionController implements GuidVersionDocs {
    private final GuidVersionService guidVersionService;

    /** 가이드 버전 목록 조회 */
    @Override
    @GetMapping
    public ResponseVo list(@PathVariable long documentId,
                           @RequestParam(name = "page_number", defaultValue = "1") int pageNumber,
                           @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        return ResponseVo.buildResponse(PageResponse.from(this.guidVersionService.list(documentId, pageNumber, pageSize)
                .map(GuidVersionResponse::from)));
    }

    /** 가이드 이전 버전 상세 조회 */
    @Override
    @GetMapping("/{versionId}")
    public ResponseVo get(@PathVariable long documentId, @PathVariable long versionId) {
        return ResponseVo.buildResponse(GuidDetailsResponse.from(this.guidVersionService.get(documentId, versionId)));
    }

    /** 가이드 이전 버전 복원 */
    @Override
    @PostMapping(path = "/{versionId}/restore", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo restore(@PathVariable long documentId, @PathVariable long versionId,
                              @Valid @RequestBody GuidVersionRestoreRequest req) {
        return ResponseVo.buildResponse(GuidDetailsResponse.from(this.guidVersionService.restore(
                documentId, versionId, req.getExpectedUpdatedAt())));
    }
}
