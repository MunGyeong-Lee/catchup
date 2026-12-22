package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.DocumentDraftRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateResponse;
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
    @Operation(summary = "템플릿 없는 문서 만들기", description = "유형과 작성 규칙으로 항목 순서를 설계해 "
            + "문서와 최초 버전만 저장한다. 소재 미지정 시 유형별 최근 본인 이력·경험·자격증 중 위치별 최대 3개를 연결한다. "
            + "지원회사만 지정하면 공고와 일치하는 자료로 한정한다. 빈 source_ids, 직접 입력 또는 auto_materials=false는 자동 배정하지 않는다. manual이면 연결과 자동 배정 없이 시작한다. 그리드형 AI 초안은 빈 작성 영역만 준비한다. "
            + "레퍼런스가 있으면 범위별 분석으로 빈 페이지와 서식을 제안하고 자료명과 분석은 저장하지 않는다. "
            + "기본 템플릿 선택은 건너뛰고 개인 지침과 즐겨찾기를 독립 복사한다. 빈 문자열과 빈 목록은 상속을 해제한다. "
            + "명시한 두 열 배치와 프로젝트 반복이 우선한다. 계획·본문·완성 디자인은 생성하지 않는다.")
    @ApiResponse(responseCode = "201", description = "새 문서 식별자",
            content = @Content(schema = @Schema(implementation = DraftEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "유형 누락 또는 작성 조건 오류")
    @ApiResponse(responseCode = "404", description = "선택 소스 또는 연결 없음")
    @ApiResponse(responseCode = "429", description = "ChatGPT 사용량 초과")
    @ApiResponse(responseCode = "502", description = "잘못된 구조 응답")
    @ApiResponse(responseCode = "409", description = "개인 설정 변경 후 다시 조회 필요")
    public ResponseVo createDraft(DocumentDraftRequest req);

    @Operation(summary = "작성 계획 조회", description = "연결 없이 현재 선택 가능한 사실 소재와 계획을 조회한다.")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Envelope.class)))
    @ApiResponse(responseCode = "409", description = "COPY_SOURCE_CHANGED · 사본 사실 소스 검토 필요")
    public ResponseVo get(long documentId);

    @Operation(summary = "작성 계획 제안", description = "공고 조건과 선택 소재, 표현 분석을 사용한다. "
            + "동일 문항에서 한 경험의 서로 다른 기여와 성과는 두 문단에 나눌 수 있다. "
            + "명시적으로 비운 소재는 유지하며 저장하거나 본문과 디자인을 생성하지 않는다.")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = Envelope.class)))
    @ApiResponse(responseCode = "404", description = "문서, 소재 또는 연결 없음")
    @ApiResponse(responseCode = "429", description = "ChatGPT 사용량 초과")
    @ApiResponse(responseCode = "502", description = "잘못된 계획 응답")
    @ApiResponse(responseCode = "409", description = "COPY_SOURCE_CHANGED · 사본 사실 소스 검토 필요")
    public ResponseVo suggest(long documentId);

    @Operation(summary = "작성 계획 저장", description = "검토한 전체 위치를 저장한다. 본문과 디자인은 유지한다.")
    @ApiResponse(responseCode = "200", description = "계획 저장 완료")
    @ApiResponse(responseCode = "400", description = "위치 또는 선택한 사실 소재 불일치")
    @ApiResponse(responseCode = "409", description = "검토 후 문서 변경 또는 사본 사실 소스 검토 필요")
    public ResponseVo update(long documentId, WritingPlanRequest request);

    /** 공통 응답 안의 문서 등록 결과를 문서화한다. */
    @Getter
    public static final class DraftEnvelope {
        private GuidCreateResponse response;
    }

    /** 공통 응답 안의 계획 구조를 문서화한다. */
    @Getter
    public static final class Envelope {
        private WritingPlanResponse response;
    }
}
