package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateResponse;
import com.moon.catchup.service.guid.GuidService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 가이드 등록 HTTP 요청을 처리한다. */
@RestController
@RequiredArgsConstructor
public class GuidController implements GuidDocs {
    private final GuidService guidService;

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
