package com.moon.catchup.controller.guid;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.PortfolioReferenceResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Getter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

/** 이력서, 경력기술서, 포트폴리오 가이드별 레퍼런스 파일의 등록 및 원본 관리 API를 문서화한다. */
@Tag(name = "Guides")
@ApiResponse(responseCode = "404", description = "가이드가 없거나 해당 가이드에 지정한 첨부가 없음")
@ApiResponse(responseCode = "400", description = "자기소개서, 파일 형식·개수·페이지·화소 제한 위반")
public interface PortfolioReferenceDocs {
    public static final String LIMITS = "이력서, 경력기술서, 포트폴리오에 multipart의 file로 PDF, JPG/JPEG, PNG, WebP 한 개를 전송합니다. "
            + "가이드당 최대 5개, 파일당 20MiB, 암호화되지 않은 PDF 1~10쪽, 이미지 4천만 화소 이하. "
            + "원본은 가이드에 보관하며 공통 디자인 분석에만 페이지별 축소본을 전송합니다.";

    /**
     * 레퍼런스 목록 조회
     * @param documentId 가이드 식별자
     * @return 첨부 목록
     */
    @Operation(summary = "레퍼런스 목록 조회")
    @ApiResponse(responseCode = "200", description = "등록 순서의 첨부 목록",
            content = @Content(schema = @Schema(implementation = ReferenceListEnvelope.class)))
    public ResponseVo getReferences(long documentId);

    /**
     * 원본 다운로드
     * @param documentId 가이드 식별자
     * @param referenceId 첨부 식별자
     * @return 원본 파일
     */
    @Operation(summary = "레퍼런스 원본 다운로드")
    @ApiResponse(responseCode = "200", description = "첨부 원본",
            content = @Content(schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> getOriginal(long documentId, UUID referenceId);

    /**
     * 레퍼런스 등록
     * @param documentId 가이드 식별자
     * @param file 원본 파일
     * @return 등록한 첨부
     */
    @Operation(summary = "레퍼런스 등록", description = LIMITS)
    @ApiResponse(responseCode = "201", description = "등록한 첨부",
            content = @Content(schema = @Schema(implementation = ReferenceEnvelope.class)))
    @ApiResponse(responseCode = "413", description = "파일당 20MiB 초과")
    public ResponseVo createReference(long documentId, MultipartFile file);

    /**
     * 레퍼런스 교체
     * @param documentId 가이드 식별자
     * @param referenceId 기존 첨부 식별자
     * @param file 새 원본 파일
     * @return 교체한 첨부
     */
    @Operation(summary = "레퍼런스 교체", description = LIMITS + " 교체하면 기존 첨부 식별자가 무효화됩니다.")
    @ApiResponse(responseCode = "200", description = "교체한 첨부",
            content = @Content(schema = @Schema(implementation = ReferenceEnvelope.class)))
    @ApiResponse(responseCode = "413", description = "파일당 20MiB 초과")
    public ResponseVo updateReference(long documentId, UUID referenceId, MultipartFile file);

    /**
     * 레퍼런스 삭제
     * @param documentId 가이드 식별자
     * @param referenceId 첨부 식별자
     * @return 공통 성공 응답
     */
    @Operation(summary = "레퍼런스 원본과 분석 이미지 삭제")
    @ApiResponse(responseCode = "200", description = "삭제 완료")
    public ResponseVo deleteReference(long documentId, UUID referenceId);

    /** 목록 조회 성공 응답 형식을 문서화한다. */
    @Getter
    public static final class ReferenceListEnvelope {
        private String error;
        @JsonProperty("error_message")
        private String errorMessage;
        private List<PortfolioReferenceResponse> response;
    }

    /** 등록·교체 성공 응답 형식을 문서화한다. */
    @Getter
    public static final class ReferenceEnvelope {
        private String error;
        @JsonProperty("error_message")
        private String errorMessage;
        private PortfolioReferenceResponse response;
    }
}
