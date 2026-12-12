package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateResponse;
import com.moon.catchup.controller.guid.dto.GuidDetailsResponse;
import com.moon.catchup.controller.guid.dto.GuidListResponse;
import com.moon.catchup.service.guid.GuidService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 가이드 등록과 목록·상세 조회 HTTP 요청을 처리한다. */
@RestController
@RequiredArgsConstructor
public class GuidController implements GuidDocs {
    private final GuidService guidService;

    /**
     * 가이드 상세 조회
     *
     * @param documentId 저장된 가이드 식별자
     * @return 저장된 템플릿 복사본과 작성 설정을 담은 공통 응답
     * @throws ApiException 해당 식별자의 가이드가 없는 경우
     */
    @Override
    @GetMapping("/api/documents/{documentId}")
    public ResponseVo get(@PathVariable("documentId") long documentId) {
        return ResponseVo.buildResponse(GuidDetailsResponse.from(this.guidService.get(documentId)));
    }

    /**
     * 가이드 목록 조회
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지당 항목 수
     * @return 최근 등록순의 가이드 목록 페이지를 담은 공통 응답
     * @throws ApiException 페이지 번호 또는 크기가 유효하지 않은 경우
     */
    @Override
    @GetMapping("/api/documents")
    public ResponseVo list(@RequestParam(name = "page_number", defaultValue = "1") int pageNumber,
                           @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        return ResponseVo.buildResponse(PageResponse.from(
                this.guidService.list(pageNumber, pageSize).map(GuidListResponse::from)));
    }

    /**
     * 가이드 등록
     *
     * @param req 가이드 유형, 선택한 템플릿과 페이지별 작성 설정
     * @return 등록한 가이드 식별자를 담은 공통 응답
     * @throws ApiException 템플릿이나 소스가 없거나 작성 설정이 유효하지 않은 경우
     */
    @Override
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping(path = "/api/documents", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo create(@Valid @RequestBody GuidCreateRequest req) {
        long guidId = this.guidService.create(req);
        return ResponseVo.buildResponse(new GuidCreateResponse(guidId));
    }
}
