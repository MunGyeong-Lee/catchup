package com.moon.catchup.controller.template;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.template.dto.BlockCapacityRequest;
import com.moon.catchup.controller.template.dto.BlockCapacityResponse;
import com.moon.catchup.controller.template.dto.ReferenceTemplateRequest;
import com.moon.catchup.controller.template.dto.ReferenceTemplateResponse;
import com.moon.catchup.controller.template.dto.TemplateCreateRequest;
import com.moon.catchup.controller.template.dto.TemplateCreateResponse;
import com.moon.catchup.controller.template.dto.TemplateListResponse;
import com.moon.catchup.controller.template.dto.TemplateResponse;
import com.moon.catchup.controller.template.dto.TemplateUpdateRequest;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateLayoutType;
import com.moon.catchup.service.template.ReferenceTemplateService;
import com.moon.catchup.service.template.TemplateService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 템플릿 등록, 수정, 삭제와 목록·상세 조회 HTTP 요청을 처리한다. */
@RestController
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "false", matchIfMissing = true)
@RequiredArgsConstructor
public class TemplateController implements TemplateDocs {
    private final TemplateService templateService;
    private final ReferenceTemplateService referenceTemplateService;

    /** 레퍼런스 기반 템플릿 제안
     * @param req 분석 자료와 작성 조건
     * @return 저장 전 편집할 제안 */
    @Override
    @PostMapping("/api/templates/suggestions")
    public ResponseVo suggest(@Valid @RequestBody ReferenceTemplateRequest req) {
        return ResponseVo.buildResponse(ReferenceTemplateResponse.from(this.referenceTemplateService.suggest(
                req.getReferences(), req.getDocumentType(), req.getRules())));
    }

    /**
     * 블록 작성 분량 확인
     * @param req 블록 치수와 현재 콘텐츠, 공통 서식
     * @return 실제 초과 여부와 작성 권장량
     */
    @Override
    @PostMapping("/api/templates/block-capacity")
    public ResponseVo getBlockCapacity(@Valid @RequestBody BlockCapacityRequest req) {
        return ResponseVo.buildResponse(BlockCapacityResponse.from(
                this.templateService.getBlockCapacity(req.getBlock(), req.getCommonStyle())));
    }

    /**
     * 템플릿 목록 조회
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지당 항목 수
     * @return 최근 등록순의 목록 페이지를 담은 공통 응답
     * @throws ApiException 페이지 번호 또는 크기가 유효하지 않은 경우
     */
    @Override
    @GetMapping("/api/templates")
    public ResponseVo list(@RequestParam(name = "page_number", defaultValue = "1") int pageNumber,
                           @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        return ResponseVo.buildResponse(PageResponse.from(
                this.templateService.list(pageNumber, pageSize).map(TemplateListResponse::from)));
    }

    /**
     * 템플릿 상세 조회
     *
     * @param templateId 조회할 템플릿 식별자
     * @return 저장된 템플릿과 편집 구조를 담은 공통 응답
     * @throws ApiException 해당 템플릿이 없는 경우
     */
    @Override
    @GetMapping("/api/templates/{templateId}")
    public ResponseVo getTemplate(@PathVariable long templateId) {
        return ResponseVo.buildResponse(TemplateResponse.from(this.templateService.getTemplate(templateId)));
    }

    /**
     * 템플릿 등록
     *
     * @param req 문서 유형, 제목과 편집 구조
     * @return 등록 식별자를 담은 공통 응답
     * @throws ApiException 요청 형식이나 템플릿 입력이 유효하지 않은 경우
     */
    @Override
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping(path = "/api/templates", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo create(@Valid @RequestBody TemplateCreateRequest req) {
        TemplateDocumentType documentType = req.getDocumentType();
        long templateId = documentType.getLayoutType() == TemplateLayoutType.GRID
                ? this.templateService.createGrid(documentType, req)
                : this.templateService.createParagraph(documentType, req);
        return ResponseVo.buildResponse(new TemplateCreateResponse(templateId));
    }

    /**
     * 템플릿 수정
     *
     * @param templateId 수정할 템플릿 식별자
     * @param req 문서 유형과 교체할 제목 및 전체 편집 구조
     * @return 응답 데이터가 없는 공통 성공 응답
     * @throws ApiException 템플릿이 없거나 문서 유형 또는 편집 구조가 유효하지 않은 경우
     */
    @Override
    @PutMapping(path = "/api/templates/{templateId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo updateTemplate(@PathVariable long templateId, @Valid @RequestBody TemplateUpdateRequest req) {
        this.templateService.updateTemplate(templateId, req);
        return ResponseVo.buildResponse();
    }

    /**
     * 템플릿 삭제
     *
     * @param templateId 삭제할 템플릿 식별자
     * @return 응답 데이터가 없는 공통 성공 응답
     * @throws ApiException 삭제할 템플릿이 없는 경우
     */
    @Override
    @DeleteMapping("/api/templates/{templateId}")
    public ResponseVo deleteTemplate(@PathVariable long templateId) {
        this.templateService.deleteTemplate(templateId);
        return ResponseVo.buildResponse();
    }
}
