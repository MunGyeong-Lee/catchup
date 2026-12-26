package com.moon.catchup.controller.document;

import java.util.UUID;

import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.document.dto.DocumentAssetResponse;
import com.moon.catchup.controller.document.dto.DocumentCreateRequest;
import com.moon.catchup.controller.document.dto.DocumentResponse;
import com.moon.catchup.controller.document.dto.DocumentSaveRequest;
import com.moon.catchup.controller.document.dto.DocumentSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.Getter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

/** 수동 저장과 독립 복사 및 이미지 API의 응답을 정의한다. */
@ApiResponse(responseCode = "400", description = "본문, 소스, 템플릿 또는 이미지 검증 실패")
@ApiResponse(responseCode = "404", description = "소유 대상 없음. 저장 직전 삭제된 소스와 템플릿은 SOURCE_NOT_FOUND 또는 TEMPLATE_NOT_FOUND로 전체 저장을 취소합니다.")
@ApiResponse(responseCode = "409", description = "DOCUMENT_REVISION_CONFLICT 기준 버전 불일치")
@ApiResponse(responseCode = "503", description = "이미지 저장소 오류")
public interface DocumentDocs {
    @Operation(summary = "문서 목록 조회",
            description = "정렬은 title, documentType, updatedAt, documentId에 :ASC 또는 :DESC를 붙여 쉼표로 구분합니다.")
    @ApiResponse(responseCode = "200", description = "문서 목록 조회 성공",
            content = @Content(schema = @Schema(implementation = DocumentPageEnvelope.class)))
    public ResponseVo getList(int pageNumber, int pageSize, String orderBy);

    @Operation(summary = "문서 상세 조회")
    @ApiResponse(responseCode = "200", description = "문서 상세 조회 성공",
            content = @Content(schema = @Schema(implementation = DocumentDetailsEnvelope.class)))
    public ResponseVo get(Long documentId);

    @Operation(summary = "문서 삭제")
    @ApiResponse(responseCode = "200", description = "문서 삭제 성공")
    public ResponseVo delete(Long documentId, Long revision);

    @Operation(summary = "문서 이미지 등록",
            description = "PNG 또는 JPEG 20MB, 1600만 픽셀 이하만 허용합니다.")
    @ApiResponse(responseCode = "201", description = "문서 이미지 등록 성공",
            content = @Content(schema = @Schema(implementation = DocumentAssetEnvelope.class)))
    public ResponseVo createAsset(Long documentId, MultipartFile file);

    @Operation(summary = "문서 이미지 조회")
    @ApiResponse(responseCode = "200", description = "문서 이미지 조회 성공",
            content = {@Content(mediaType = "image/png"), @Content(mediaType = "image/jpeg")})
    public ResponseEntity<byte[]> getAsset(Long documentId, UUID assetId);

    @Operation(summary = "문서 이미지 삭제",
            description = "본문에 연결된 이미지는 삭제할 수 없습니다.")
    @ApiResponse(responseCode = "200", description = "문서 이미지 삭제 성공")
    public ResponseVo deleteAsset(Long documentId, UUID assetId);

    @Operation(summary = "문서 등록 (JSON 요청)",
            description = "제목과 유형만 지정하면 빈 문서를 만듭니다. templateId만 추가하면 새 UUID로 구조를 복사하고, content를 보내면 편집한 본문을 보존합니다.")
    @ApiResponse(responseCode = "201", description = "문서 등록 (JSON 요청) 성공",
            content = @Content(schema = @Schema(implementation = DocumentDetailsEnvelope.class)))
    public ResponseVo create(DocumentCreateRequest req);

    @Operation(summary = "문서 등록 (이미지 포함)",
            description = "document는 application/json 파트입니다. PNG/JPEG 파일 파트 이름에 본문의 임시 assetId UUID를 사용하면 새 UUID로 대체합니다.")
    @ApiResponse(responseCode = "201", description = "문서 등록 (이미지 포함) 성공",
            content = @Content(schema = @Schema(implementation = DocumentDetailsEnvelope.class)))
    public ResponseVo createWithImages(DocumentCreateRequest req, MultipartHttpServletRequest request);

    @Operation(summary = "문서 수정 (JSON 요청)",
            description = "미저장 본문과 전체 소스 목록을 전달합니다. templateId 생략 시 연결을 해제합니다.")
    @ApiResponse(responseCode = "200", description = "문서 수정 (JSON 요청) 성공",
            content = @Content(schema = @Schema(implementation = DocumentDetailsEnvelope.class)))
    public ResponseVo update(Long documentId, DocumentSaveRequest req);

    @Operation(summary = "문서 수정 (이미지 포함)",
            description = "document는 application/json 파트입니다. PNG/JPEG 파일 파트 이름에 본문의 임시 assetId UUID를 사용하면 새 UUID로 대체합니다.")
    @ApiResponse(responseCode = "200", description = "문서 수정 (이미지 포함) 성공",
            content = @Content(schema = @Schema(implementation = DocumentDetailsEnvelope.class)))
    public ResponseVo updateWithImages(Long documentId, DocumentSaveRequest req, MultipartHttpServletRequest request);

    @Operation(summary = "문서 독립 복사 (JSON 요청)",
            description = "미저장 본문과 전체 소스 목록을 전달합니다. templateId 생략 시 연결을 해제합니다.")
    @ApiResponse(responseCode = "201", description = "문서 독립 복사 (JSON 요청) 성공",
            content = @Content(schema = @Schema(implementation = DocumentDetailsEnvelope.class)))
    public ResponseVo copy(Long documentId, DocumentSaveRequest req);

    @Operation(summary = "문서 독립 복사 (이미지 포함)",
            description = "document는 application/json 파트입니다. PNG/JPEG 파일 파트 이름에 본문의 임시 assetId UUID를 사용하면 새 UUID로 대체합니다.")
    @ApiResponse(responseCode = "201", description = "문서 독립 복사 (이미지 포함) 성공",
            content = @Content(schema = @Schema(implementation = DocumentDetailsEnvelope.class)))
    public ResponseVo copyWithImages(Long documentId, DocumentSaveRequest req, MultipartHttpServletRequest request);

    /** 정상 응답의 OpenAPI 스키마를 정의한다. */
    @Getter
    public static final class DocumentPageEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private PageResponse<DocumentSummaryResponse> response;
    }

    /** 정상 응답의 OpenAPI 스키마를 정의한다. */
    @Getter
    public static final class DocumentDetailsEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private DocumentResponse response;
    }

    /** 정상 응답의 OpenAPI 스키마를 정의한다. */
    @Getter
    public static final class DocumentAssetEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private DocumentAssetResponse response;
    }
}
