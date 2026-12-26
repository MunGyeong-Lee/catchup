package com.moon.catchup.controller.document;

import com.moon.catchup.controller.document.dto.DocumentChatRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 저장과 독립적인 문서 대화 스트림 계약을 정의한다. */
public interface DocumentChatDocs {
    /**
     * 문서 대화 스트림을 연다.
     * <p>요청 당시 로그인 세션이 폐기되거나 만료되면 완료 이벤트 없이 닫는다.
     * 편집 세션 식별자가 같아도 다른 로그인 세션은 유지한다.
     * @param request 현재 편집 상태와 사용자 입력
     * @return 요청별 단방향 이벤트 스트림
     */
    @Operation(summary = "문서 AI 대화", description = """
            POST 요청마다 하나의 SSE 스트림을 엽니다. 모든 data는 sessionId, requestId가 있는 JSON입니다.
            started 이후 message_delta{text}와 question{question,options:string[],allowFreeInput:true}을 전달합니다.
            GUIDE 충돌 시 question에 guideVersion을 포함합니다. 다음 message가 가이드 적용이면 해당 버전에
            한해 편집하고, 대화 유지면 본문을 보존합니다. 다른 입력은 다시 확인합니다.
            첫 document_operation{operation:명령 객체} 직전에 edit_started를 한 번 보냅니다.
            completed는 생성 종료이며 같은 요청의 모든 명령 적용 후에만 확정합니다.
            error{code:업무 오류 코드}는 실패 종료입니다. 중단, 잘못된 이벤트, 완료 전 단절도 복원합니다.
            요청 당시 로그인이 폐기되거나 만료되면 해당 로그인의 스트림만 error나 completed 없이 닫습니다.
            JSON의 sessionId는 편집 세션 식별자이며 로그인 세션과 독립적입니다.
            세션 전환 시 이전 스트림과 대화를 폐기합니다. 서버는 대화와 문서를 저장하지 않습니다.
            """)
    @ApiResponse(responseCode = "200", description = "대화 시작 또는 AI 연결 실패를 포함한 오류 이벤트",
            content = @Content(mediaType = "text/event-stream"))
    @ApiResponse(responseCode = "400", description = "잘못된 대화 요청")
    @ApiResponse(responseCode = "401", description = "로그인 필요")
    @ApiResponse(responseCode = "403", description = "허용되지 않은 요청 출처")
    public SseEmitter chat(DocumentChatRequest request);
}
