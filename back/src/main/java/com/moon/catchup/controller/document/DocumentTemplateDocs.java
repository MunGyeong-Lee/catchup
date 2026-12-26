package com.moon.catchup.controller.document;

import java.util.Map;

import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.document.dto.DocumentTemplateRequest;
import com.moon.catchup.controller.document.dto.DocumentTemplateResponse;
import com.moon.catchup.domain.document.DocumentType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Getter;

/** 자유배치 템플릿의 요청과 응답을 문서화한다. */
@Tag(name = "Document Templates")
@ApiResponse(responseCode = "400", description = "유형, 배치 또는 입력 오류")
@ApiResponse(responseCode = "404", description = "본인 템플릿 없음")
public interface DocumentTemplateDocs {
    /** 템플릿 목록 조회
     * @param documentType 문서 유형
     * @param pageNumber 페이지 번호
     * @param pageSize 페이지 크기
     * @return 목록 조회 결과 */
    @Operation(summary = "템플릿 목록 조회", description = "유형별 최신 수정순, 페이지는 1부터 최대 100개")
    @ApiResponse(responseCode = "200", description = "목록 조회 성공",
            content = @Content(schema = @Schema(implementation = TemplatePageEnvelope.class)))
    public ResponseVo getList(DocumentType documentType, int pageNumber, int pageSize);

    /** 템플릿 상세 조회
     * @param templateId 템플릿 ID
     * @return 상세 조회 결과 */
    @Operation(summary = "템플릿 상세 조회", description = "소유자의 구조와 버전 조회")
    @ApiResponse(responseCode = "200", description = "상세 조회 성공",
            content = @Content(schema = @Schema(implementation = TemplateDetailEnvelope.class)))
    public ResponseVo get(Long templateId);

    /** 템플릿 등록
     * @param req 제목, 유형과 구조
     * @return 등록 결과 */
    @Operation(summary = "템플릿 등록", description = "revision을 생략한다. 소재, AI 설정은 제거하고 표는 빈 칸만 보관한다.")
    @ApiResponse(responseCode = "201", description = "등록 성공",
            content = @Content(schema = @Schema(implementation = TemplateDetailEnvelope.class)))
    public ResponseVo create(DocumentTemplateRequest req);

    /** 템플릿 수정
     * @param templateId 템플릿 ID
     * @param req 제목, 유형과 구조
     * @return 수정 결과 */
    @Operation(summary = "템플릿 수정", description = "유형 변경 불가, 현재 revision 필수")
    @ApiResponse(responseCode = "200", description = "수정 성공",
            content = @Content(schema = @Schema(implementation = TemplateDetailEnvelope.class)))
    @ApiResponse(responseCode = "409", description = "템플릿 버전 충돌")
    public ResponseVo update(Long templateId, DocumentTemplateRequest req);

    /** 템플릿 삭제
     * @param templateId 템플릿 ID
     * @param revision 현재 버전
     * @return 삭제 결과 */
    @Operation(summary = "템플릿 삭제", description = "현재 revision 필수, 적용 문서 보존")
    @ApiResponse(responseCode = "200", description = "삭제 성공")
    @ApiResponse(responseCode = "409", description = "템플릿 버전 충돌")
    public ResponseVo delete(Long templateId, Long revision);

    /** 템플릿 독립 복사
     * @param templateId 템플릿 ID
     * @param documentType 문서 유형
     * @return 독립 복사 결과 */
    @Operation(summary = "템플릿 독립 복사", description = "같은 유형 문서에 적용할 새 UUID의 content 반환, 자기소개서 제외")
    @ApiResponse(responseCode = "200", description = "독립 복사 성공",
            content = @Content(schema = @Schema(implementation = StructureEnvelope.class)))
    public ResponseVo copy(Long templateId, DocumentType documentType);

    /** 템플릿 응답의 OpenAPI 구조를 정의한다. */
    @Getter
    public abstract class TemplateEnvelope<T> {
        @Schema(types = "null")
        private String error;
        @Schema(name = "error_message", types = "null")
        private String errorMessage;
        private T response;
    }

    /** 상세·등록·수정 응답을 문서화한다. */
    public final class TemplateDetailEnvelope extends TemplateEnvelope<DocumentTemplateResponse> {
    }

    /** 페이지 응답을 문서화한다. */
    public final class TemplatePageEnvelope extends TemplateEnvelope<PageResponse<DocumentTemplateResponse>> {
    }

    /** 문서 content로 전달할 구조를 문서화한다. */
    public final class StructureEnvelope extends TemplateEnvelope<Map<String, Object>> {
    }
}
