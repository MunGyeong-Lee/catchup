package com.moon.catchup.controller.document;

import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.document.dto.DocumentTemplateRequest;
import com.moon.catchup.controller.document.dto.DocumentTemplateResponse;
import com.moon.catchup.domain.document.DocumentType;
import com.moon.catchup.service.document.DocumentTemplateService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 자유배치 템플릿 관리와 독립 복사 요청을 처리한다. */
@RestController
@RequestMapping("/api/templates")
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocumentTemplateController implements DocumentTemplateDocs {
    private final DocumentTemplateService documentTemplateService;

    /** 템플릿 목록 조회
     * @param documentType 문서 유형
     * @param pageNumber 페이지 번호
     * @param pageSize 페이지 크기
     * @return 목록 조회 결과 */
    @Override
    @GetMapping
    public ResponseVo getList(@RequestParam(required = false) DocumentType documentType,
            @RequestParam(name = "page_number", defaultValue = "1") int pageNumber,
            @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        return ResponseVo.buildResponse(PageResponse.from(this.documentTemplateService.getList(documentType, pageNumber, pageSize)
                .map(DocumentTemplateResponse::from)));
    }

    /** 템플릿 상세 조회
     * @param templateId 템플릿 ID
     * @return 상세 조회 결과 */
    @Override
    @GetMapping("/{templateId}")
    public ResponseVo get(@PathVariable Long templateId) {
        return ResponseVo.buildResponse(DocumentTemplateResponse.from(this.documentTemplateService.get(templateId)));
    }

    /** 템플릿 등록
     * @param req 제목, 유형과 구조
     * @return 등록 결과 */
    @Override
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseVo create(@Valid @RequestBody DocumentTemplateRequest req) {
        return ResponseVo.buildResponse(DocumentTemplateResponse.from(this.documentTemplateService.create(req)));
    }

    /** 템플릿 수정
     * @param templateId 템플릿 ID
     * @param req 제목, 유형과 구조
     * @return 수정 결과 */
    @Override
    @PutMapping("/{templateId}")
    public ResponseVo update(@PathVariable Long templateId,
            @Valid @RequestBody DocumentTemplateRequest req) {
        return ResponseVo.buildResponse(DocumentTemplateResponse.from(this.documentTemplateService.update(templateId, req)));
    }

    /** 템플릿 삭제
     * @param templateId 템플릿 ID
     * @param revision 현재 버전
     * @return 삭제 결과 */
    @Override
    @DeleteMapping("/{templateId}")
    public ResponseVo delete(@PathVariable Long templateId,
            @RequestParam Long revision) {
        this.documentTemplateService.delete(templateId, revision);
        return ResponseVo.buildResponse();
    }

    /** 템플릿 독립 복사
     * @param templateId 템플릿 ID
     * @param documentType 문서 유형
     * @return 독립 복사 결과 */
    @Override
    @GetMapping("/{templateId}/copy")
    public ResponseVo copy(@PathVariable Long templateId,
            @RequestParam DocumentType documentType) {
        return ResponseVo.buildResponse(this.documentTemplateService.copyStructure(templateId, documentType));
    }
}
