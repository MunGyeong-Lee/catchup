package com.moon.catchup.controller.source;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.source.dto.SourceExtractionResponse;
import com.moon.catchup.service.source.SourceExtractionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 등록 전 본인 문서의 검토 요청을 처리한다. */
@RestController
@RequiredArgsConstructor
public class SourceExtractionController implements SourceExtractionDocs {
    private final SourceExtractionService sourceExtractionService;

    /** 소스 후보 추출. {@inheritDoc} */
    @Override
    @PostMapping(value = "/api/sources/extract", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseVo extract(@RequestPart("file") MultipartFile file) {
        return ResponseVo.buildResponse(SourceExtractionResponse.from(this.sourceExtractionService.extract(file)));
    }
}
