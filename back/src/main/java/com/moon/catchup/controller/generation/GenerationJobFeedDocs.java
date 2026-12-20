package com.moon.catchup.controller.generation;

import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.generation.dto.GenerationJobSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.Getter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 생성 이력 페이지와 재연결 가능한 작업 알림의 응답 형식을 설명한다. */
@ApiResponse(responseCode = "400", description = "잘못된 페이지, 순번 또는 쿼리")
@ApiResponse(responseCode = "403", description = "허용되지 않는 요청 출처")
@ApiResponse(responseCode = "401", description = "Catchup 로그인 세션 누락, 만료 또는 로그아웃")
public interface GenerationJobFeedDocs {
    /**
     * AI 생성 작업 목록 조회
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 1~100 사이의 페이지 크기
     * @return 접수 시각과 작업 UUID 내림차순의 현재 요청자 이력
     */
    @Operation(summary = "AI 생성 작업 목록 조회", description = "현재 로그인 사용자의 작업만 조회합니다. "
            + "삭제된 가이드의 제목은 삭제 직전 기준이며 guid_id는 null입니다. 본문과 생성 입력은 제외됩니다.")
    @ApiResponse(responseCode = "200", description = "작업 목록과 페이지 정보",
            content = @Content(schema = @Schema(implementation = GenerationJobPageEnvelope.class)))
    public ResponseVo list(@Parameter(schema = @Schema(minimum = "1", defaultValue = "1")) int pageNumber,
                           @Parameter(schema = @Schema(minimum = "1", maximum = "100", defaultValue = "20")) int pageSize);

    /**
     * AI 생성 작업 상태 구독
     * @param after 마지막으로 받은 변경 순번
     * @param lastEventId EventSource가 보낸 마지막 순번. 쿼리보다 우선
     * @return job과 ready 이벤트를 전달하는 스트림
     */
    @Operation(summary = "AI 생성 작업 상태 구독", description = """
            로그인 사용자 본인의 상태만 전송하며 로그아웃 또는 세션 만료 시 이 세션에서 연 연결을 종료합니다.
            처음 연결하면 현재 순번을 id와 data에 담은 ready를 보냅니다. 재연결 시 Last-Event-ID 또는 after보다
            큰 작업별 최신 상태를 순번 오름차순으로 먼저 전송하고 ready를 보냅니다. 이후에는 커밋된 변경만 보냅니다.
            job의 id는 event_id이며 data는 목록 한 항목의 JSON입니다. 15초간 변경이 없으면 주석으로 연결을 확인합니다.
            """)
    @ApiResponse(responseCode = "200", description = "생성 상태 변경 이벤트",
            content = @Content(mediaType = "text/event-stream", schema = @Schema(type = "string"),
                    examples = @ExampleObject(value = """
                            id:41
                            event:ready
                            data:41

                            id:42
                            event:job
                            data:{"job_id":"36e9cc5b-2bf3-4914-a39b-ebb051abe273","guid_id":7,"guid_title":"포트폴리오",
                            data:"created_at":"2026-12-20T01:00:00Z","status":"SUCCEEDED","failure_reason":null,"application_status":"APPLIED","event_id":42}

                            """)))
    public SseEmitter events(@Parameter(name = "after", in = ParameterIn.QUERY, schema = @Schema(minimum = "0")) Long after,
                             @Parameter(name = "Last-Event-ID", in = ParameterIn.HEADER,
                                     schema = @Schema(minimum = "0")) Long lastEventId);

    /** OpenAPI 문서에 표시할 작업 목록의 정상 응답이다. */
    @Getter
    public static final class GenerationJobPageEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private PageResponse<GenerationJobSummaryResponse> response;
    }
}
