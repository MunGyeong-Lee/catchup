package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.WritingPlanRequest;
import com.moon.catchup.controller.guid.dto.WritingPlanResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.Getter;

/** 작성 계획의 검토와 저장 계약을 설명한다. */
@ApiResponse(responseCode = "404", description = "본인 문서 또는 선택 소스 없음")
public interface WritingPlanDocs {
    @Operation(summary = "작성 계획 조회", description = "연결 없이 현재 선택 가능한 사실 소재와 계획을 조회한다.")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Envelope.class)))
    public ResponseVo get(long documentId);

    @Operation(summary = "작성 계획 제안", description = "공고 조건과 선택 소재, 표현 분석을 사용한다. "
            + "동일 문항에서 한 경험의 서로 다른 기여와 성과는 두 문단에 나눌 수 있다. "
            + "명시적으로 비운 소재는 유지하며 저장하거나 본문과 디자인을 생성하지 않는다.")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Envelope.class)))
    @ApiResponse(responseCode = "404", description = "문서, 소재 또는 연결 없음")
    @ApiResponse(responseCode = "429", description = "ChatGPT 사용량 초과")
    @ApiResponse(responseCode = "502", description = "잘못된 계획 응답")
    public ResponseVo suggest(long documentId);

    @Operation(summary = "작성 계획 저장", description = "검토한 전체 위치를 저장한다. 본문과 디자인은 유지한다.")
    @ApiResponse(responseCode = "200", description = "계획 저장 완료")
    @ApiResponse(responseCode = "400", description = "위치 또는 선택한 사실 소재 불일치")
    @ApiResponse(responseCode = "409", description = "검토 후 문서 변경")
    public ResponseVo update(long documentId, WritingPlanRequest request);

    /** 공통 응답 안의 계획 구조를 문서화한다. */
    @Getter
    public static final class Envelope {
        private WritingPlanResponse response;
    }
}
