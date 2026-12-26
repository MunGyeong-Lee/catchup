package com.moon.catchup.controller.document.export;

import java.io.IOException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;

/** 저장 문서 전체를 내려받는 API 계약이다. */
public interface DocumentDownloadDocs {
    /**
     * 저장 문서 내려받기
     * @param documentId 문서 번호
     * @param revision 저장 버전
     * @param format 출력 형식
     * @param response 첨부 파일 응답
     * @throws IOException 파일 전송 또는 삭제 실패
     */
    @Operation(summary = "저장 문서 내려받기", description = "PDF는 모든 유형, 150dpi PNG는 자유배치만 지원합니다. "
            + "여러 장이면 page-0001.png부터 배열 순서로 ZIP에 담습니다. 글꼴은 모두 보통 굵기(400)로 포함합니다. "
            + "serif는 나눔명조, monospace는 나눔고딕코딩, 기본값 및 sans-serif는 Noto Sans KR입니다. "
            + "나눔에 없는 문자는 Noto Sans KR로 표시하고 두 글꼴에 모두 없으면 □로 대체합니다.")
    @ApiResponse(responseCode = "200", description = "UTF-8 파일명 첨부", content = {
            @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "application/zip", schema = @Schema(type = "string", format = "binary"))})
    @ApiResponse(responseCode = "400", description = "잘못된 번호·버전·형식 또는 자기소개서 PNG")
    @ApiResponse(responseCode = "401", description = "로그인 필요")
    @ApiResponse(responseCode = "404", description = "소유 문서 또는 이미지 없음")
    @ApiResponse(responseCode = "409", description = "저장 버전 변경")
    @ApiResponse(responseCode = "422", description = "텍스트 영역 초과")
    @ApiResponse(responseCode = "503", description = "변환 동시 실행 한도 또는 저장소 장애")
    public void download(@Parameter(description = "소유 문서 번호") long documentId,
                         @Parameter(description = "화면의 저장 버전") long revision,
                         @Parameter(schema = @Schema(allowableValues = {"PDF", "PNG"})) String format,
                         HttpServletResponse response) throws IOException;
}
