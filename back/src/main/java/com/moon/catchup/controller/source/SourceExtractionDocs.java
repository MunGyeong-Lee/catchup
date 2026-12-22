package com.moon.catchup.controller.source;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.source.dto.SourceExtractionResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.Getter;
import org.springframework.web.multipart.MultipartFile;

/** 사실 후보 추출의 입력 제한과 오류를 문서화한다. */
public interface SourceExtractionDocs {
    /**
     * 본인 문서에서 사실 후보를 추출한다.
     * @param file 정보 추출을 선택한 원본 한 개
     * @return 미등록 후보와 본인 소스의 비교 값
     */
    @Operation(summary = "소스 후보 추출", description = """
            본인 이력서·자기소개서·포트폴리오 한 개(PDF 최대 10쪽, JPEG, PNG, WebP, 20MiB)를
            현재 ChatGPT 연결로 한 번 분석한다. 원본과 결과는 저장하지 않는다.
            CAREER_HISTORY, EXPERIENCE, CERTIFICATION, OTHER_TEXT 후보를 검토한 뒤 선택한 항목만
            기존 소스 등록 API로 각각 저장한다. 참고 전용 파일은 추출 없이 REFERENCE로 등록한다.
            """)
    @ApiResponse(responseCode = "200", description = "검토 후보 최대 50개",
            content = @Content(schema = @Schema(implementation = ExtractionEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "누락, 손상 또는 지원하지 않는 파일")
    @ApiResponse(responseCode = "413", description = "첨부 크기 초과")
    @ApiResponse(responseCode = "403", description = "ChatGPT 연결 또는 플랜 필요")
    @ApiResponse(responseCode = "429", description = "사용량 한도 초과")
    @ApiResponse(responseCode = "502", description = "잘못된 후보 응답")
    @ApiResponse(responseCode = "503", description = "ChatGPT 사용 불가")
    @ApiResponse(responseCode = "504", description = "응답 시간 초과")
    public ResponseVo extract(MultipartFile file);

    /** 정상 응답의 검토 결과 스키마를 제공한다. */
    @Getter
    public class ExtractionEnvelope {
        private SourceExtractionResponse response;
    }
}
