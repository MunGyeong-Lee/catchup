package com.moon.catchup.controller.export;

import java.io.IOException;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.export.dto.DocumentExportRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;

/** 저장 문서 다운로드 API와 파일 응답을 문서화한다. */
@Tag(name = "가이드")
public interface DocumentExportDocs {
    /**
     * 저장 문서 다운로드
     *
     * @param documentId 양의 가이드 식별자
     * @param format 대문자 출력 형식
     * @param response 변환이 끝난 파일을 기록할 응답
     * @throws IOException 파일 전송이나 정리에 실패한 경우
     */
    @Operation(summary = "저장 문서 다운로드", description = "저장된 한 버전을 매번 변환합니다. JPG는 실제 출력 한 장이면 JPG, "
            + "여러 장이면 page-0001.jpg부터 순서대로 담은 ZIP입니다. 기본 제한은 조회와 변환 합계 60초, 인스턴스당 동시 2건입니다. "
            + "본문이 있는 DOCX에는 Noto Sans KR 글꼴을 포함합니다. 내장 글꼴 지원 여부에 따라 표시가 달라질 수 있습니다.")
    @ApiResponse(responseCode = "200", description = "변환된 파일 한 개",
            headers = @Header(name = "Content-Disposition", description = "attachment 및 UTF-8 파일명",
                    schema = @Schema(type = "string")),
            content = {
                @Content(mediaType = "application/pdf",
                        schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "image/jpeg",
                        schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "application/zip",
                        schema = @Schema(type = "string", format = "binary"))})
    @ApiResponse(responseCode = "400", description = "INVALID_REQUEST 잘못된 식별자 또는 형식 누락·오류",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "GUID_NOT_FOUND 가이드 없음",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "422", description = "DOCUMENT_EXPORT_OVERFLOW 블록 크기 초과",
            headers = @Header(name = "X-Document-Overflow", description = "원본 페이지(page), 블록(block), 초과 길이(excess, pt)의 JSON 배열. 최대 80건"),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR 이미지 읽기 또는 변환 실패",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "503", description = "DOCUMENT_EXPORT_BUSY 동시 처리 한도 초과",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "504", description = "DOCUMENT_EXPORT_TIMEOUT 변환 시간 초과",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public void download(@Parameter(schema = @Schema(type = "integer", format = "int64", minimum = "1")) long documentId,
                         @Parameter(required = true, schema = @Schema(allowableValues = {"PDF", "DOCX", "JPG"}))
                         String format, HttpServletResponse response) throws IOException;

    /**
     * 임시 본문과 디자인으로 완성본 미리보기 및 다운로드
     * @param documentId 양의 가이드 식별자
     * @param req 요청 범위와 출력 형식, 임시 본문과 디자인
     * @param response 파일 응답
     * @throws IOException 파일 전송 또는 정리 실패 시
     */
    @Operation(summary = "완성본 미리보기 및 선택 다운로드", description = "요청한 페이지 디자인과 본문은 출력에만 적용하며 원본과 이력은 변경하지 않습니다. "
            + "PDF 미리보기는 경계 밖의 내용을 잘라 표시하고, 다운로드는 초과 시 모든 형식에서 거부합니다. "
            + "DOCX에는 선택한 페이지의 본문에 사용한 Noto Sans KR 글꼴을 포함합니다. 서브셋으로 표현할 수 없으면 전체 글꼴을 포함합니다. "
            + "선택한 원본 페이지는 문서 순서로 출력합니다. 여러 장의 JPG는 ZIP 파일로 제공합니다.")
    @ApiResponse(responseCode = "200", description = "변환 파일. 미리보기 초과 위치는 X-Document-Overflow에 최대 80건 제공",
            headers = @Header(name = "Content-Disposition", description = "attachment 및 UTF-8 파일명",
                    schema = @Schema(type = "string")),
            content = {
                @Content(mediaType = "application/pdf",
                        schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "image/jpeg",
                        schema = @Schema(type = "string", format = "binary")),
                @Content(mediaType = "application/zip",
                        schema = @Schema(type = "string", format = "binary"))})
    @ApiResponse(responseCode = "400", description = "INVALID_REQUEST 잘못된 식별자 또는 형식 누락·오류",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "GUID_NOT_FOUND 가이드 없음",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "422", description = "DOCUMENT_EXPORT_OVERFLOW 블록 크기 초과",
            headers = @Header(name = "X-Document-Overflow", description = "원본 페이지(page), 블록(block), 초과 길이(excess, pt)의 JSON 배열. 최대 80건"),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR 이미지 읽기 또는 변환 실패",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "503", description = "DOCUMENT_EXPORT_BUSY 동시 처리 한도 초과",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "504", description = "DOCUMENT_EXPORT_TIMEOUT 변환 시간 초과",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public void export(long documentId, DocumentExportRequest req, HttpServletResponse response) throws IOException;
}
