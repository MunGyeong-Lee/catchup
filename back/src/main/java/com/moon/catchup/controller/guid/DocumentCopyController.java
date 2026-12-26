package com.moon.catchup.controller.guid;

import java.time.Instant;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.CompanyChangeRequest;
import com.moon.catchup.controller.guid.dto.GuidBodiesUpdateResponse;
import com.moon.catchup.controller.guid.dto.GuidCreateResponse;
import com.moon.catchup.domain.guid.CompanyChangeVo;
import com.moon.catchup.service.guid.DocumentCopyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 내 문서 복제와 사본의 회사 변경 요청을 처리한다. */
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "false", matchIfMissing = true)
@RestController
@RequiredArgsConstructor
public class DocumentCopyController implements DocumentCopyDocs {
    private final DocumentCopyService documentCopyService;

    /** 내 문서 복제 */
    @Override
    @PostMapping("/api/documents/{documentId}/copies")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseVo create(@PathVariable long documentId, @RequestParam("updated_at") Instant updatedAt) {
        return ResponseVo.buildResponse(new GuidCreateResponse(this.documentCopyService.create(documentId, updatedAt)));
    }

    /** 사본의 사실 소스 변경 반영 */
    @Override
    @PutMapping("/api/documents/{documentId}/facts/{sourceId}")
    public ResponseVo approveFact(@PathVariable long documentId, @PathVariable long sourceId,
                                  @RequestParam("updated_at") Instant updatedAt,
                                  @RequestParam("source_updated_at") Instant sourceUpdatedAt) {
        return ResponseVo.buildResponse(new GuidBodiesUpdateResponse(
                this.documentCopyService.approveFact(documentId, sourceId, updatedAt, sourceUpdatedAt)));
    }

    /** 사본 지원회사 변경 */
    @Override
    @PutMapping("/api/documents/{documentId}/company")
    public ResponseVo updateCompany(@PathVariable long documentId, @Valid @RequestBody CompanyChangeRequest req) {
        CompanyChangeVo change = CompanyChangeVo.of(req.getUpdatedAt(), req.getPreviousCompanyId(), req.getCompanyId(),
                req.getPositions(), req.getAccepted(), req.getExcluded());
        return ResponseVo.buildResponse(new GuidBodiesUpdateResponse(this.documentCopyService.updateCompany(documentId, change)));
    }
}
