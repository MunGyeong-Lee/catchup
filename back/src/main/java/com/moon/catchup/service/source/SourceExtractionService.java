package com.moon.catchup.service.source;

import org.springframework.web.multipart.MultipartFile;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.source.SourceExtractionVo;

/** 등록과 독립적으로 본인 문서의 검토 후보를 만든다. */
public interface SourceExtractionService {
    /**
     * 형식과 크기를 검사한 뒤 한 번 추출한다. 원본과 후보는 저장하지 않는다.
     * @param file 본인이 정보 추출을 선택한 문서
     * @return 근거가 있는 후보와 본인 소스 비교 값
     * @throws ApiException 파일, 연결 또는 응답 오류
     */
    public SourceExtractionVo extract(MultipartFile file);
}
