package com.moon.catchup.controller.document.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.Getter;

/** 저장 여부와 관계없이 편집기가 보낸 현재 문서와 대화 한 턴을 받는다. */
@Getter
@Schema(description = "문서 대화 요청. 저장된 문서 ID는 필요하지 않습니다.")
public class DocumentChatRequest {
    /** 편집 세션 식별자 */
    @Schema(description = "문서를 전환할 때 교체하는 UUID")
    @NotNull
    private UUID sessionId;

    /** 턴 식별자 */
    @Schema(description = "매 요청마다 새 UUID")
    @NotNull
    private UUID requestId;

    /** 문서 유형 */
    @Schema(description = "현재 문서 유형")
    @NotBlank
    @Pattern(regexp = "RESUME|CAREER_DESCRIPTION|PORTFOLIO|COVER_LETTER")
    private String documentType;

    /** 편집 중인 본문 */
    @Schema(description = "schemaVersion 1의 pages 또는 questions")
    @NotEmpty
    private Map<String, Object> content;

    /** 사용자 입력 */
    @Schema(description = "요청, 선택지 문구 또는 자유 답변")
    @NotBlank
    private String message;

    /** 선택 영역 */
    @Schema(description = "편집할 페이지, 블록 또는 문항 식별자")
    private Map<String, Object> selection;

    /** 작성 자료 */
    @Schema(description = "문서 설정. sourceIds는 요청자가 선택한 소스 ID 배열이며 본인 자료만 조회합니다. "
            + "선택 필드 visual은 pageId(선택 페이지 UUID 문자열), phase(initial 또는 review), "
            + "pageImage(data:image/jpeg;base64,... 원시 최대 512KiB, 긴 변 최대 1280px), "
            + "diagnostics(각 160자 이하 문자열 최대 20개 배열)를 모두 포함합니다.")
    private Map<String, Object> context;

    /** 현재 세션의 이전 대화 */
    @Schema(description = "확정된 이전 턴의 message 및 events 목록")
    private List<Map<String, Object>> history;
}
