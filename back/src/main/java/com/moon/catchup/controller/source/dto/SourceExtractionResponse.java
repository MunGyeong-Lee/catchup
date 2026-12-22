package com.moon.catchup.controller.source.dto;

import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.source.SourceExtractionVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 저장하지 않은 검토 후보와 중복 비교 값을 반환한다. */
@Getter
@Schema(description = "본인 문서의 사실 후보 검토")
public final class SourceExtractionResponse {
    @Schema(description = "sourceType, sourceName, evidence와 유형별 상세 문자열. 빈 배열은 추출할 사실 없음",
            example = """
                    [{"sourceType":"OTHER_TEXT","sourceName":"활동","content":"봉사","evidence":"봉사"}]
                    """)
    private final List<Map<String, String>> candidates;
    @Schema(description = "본인 전체 사실 소스의 유형, 제목, 기관, 기간 등 중복 비교 값")
    private final List<Map<String, String>> existing;

    /** 검토 결과를 응답 필드로 옮긴다. */
    private SourceExtractionResponse(SourceExtractionVo result) {
        this.candidates = result.getCandidates();
        this.existing = result.getExisting();
    }

    /**
     * 검토 결과를 응답으로 변환한다.
     * @param result 추출 및 비교 결과
     * @return 검토 응답
     */
    public static SourceExtractionResponse from(SourceExtractionVo result) {
        return new SourceExtractionResponse(result);
    }
}
