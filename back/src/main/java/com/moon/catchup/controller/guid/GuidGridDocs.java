package com.moon.catchup.controller.guid;

import java.util.UUID;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidBlockTargetRequest;
import com.moon.catchup.controller.guid.dto.GuidImageRequest;
import com.moon.catchup.controller.guid.dto.GuidTableRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 그리드 가이드의 표와 이미지 API를 문서화한다. */
@Tag(name = "가이드")
public interface GuidGridDocs {

    /**
     * 가이드 표 저장
     *
     * @param documentId 가이드 식별자
     * @param req 저장 위치와 수정 조건
     * @return 저장된 수정 시각
     */
    @Operation(summary = "가이드 표 저장", description = "TABLE 블록의 표를 교체합니다. 머리글 생략 또는 빈 배열 허용, null 금지, 공백과 빈 셀 보존.")
    @ApiResponse(responseCode = "200", description = "저장 후 updated_at. 변경이 없으면 기존 시각 유지",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidDocs.GuidBodiesUpdateEnvelope.class)))
    @ApiResponse(responseCode = "409", description = "GUID_BODY_CONFLICT 수정 시각 불일치",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "400", description = "잘못된 위치, 형식 또는 한도 초과",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "가이드가 없음",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo updateTable(long documentId, GuidTableRequest req);

    /**
     * 가이드 표 삭제
     *
     * @param documentId 가이드 식별자
     * @param req 저장 위치와 수정 조건
     * @return 저장된 수정 시각
     */
    @Operation(summary = "가이드 표 삭제", description = "TABLE 블록의 표를 비웁니다.")
    @ApiResponse(responseCode = "200", description = "저장 후 updated_at. 변경이 없으면 기존 시각 유지",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidDocs.GuidBodiesUpdateEnvelope.class)))
    @ApiResponse(responseCode = "409", description = "GUID_BODY_CONFLICT 수정 시각 불일치",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "400", description = "잘못된 위치, 형식 또는 한도 초과",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "가이드가 없음",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo deleteTable(long documentId, GuidBlockTargetRequest req);

    /**
     * 가이드 이미지 저장
     *
     * @param documentId 가이드 식별자
     * @param req 저장 위치와 수정 조건
     * @return 저장된 수정 시각
     */
    @Operation(summary = "가이드 이미지 저장", description = "IMAGE_PLACEHOLDER에 기존 PNG/JPEG 첨부를 복사합니다. "
            + "입력과 PNG 결과 각각 20 MiB 이하, 최대 1600만 픽셀, 대체 설명은 비공백 500자 이하입니다.")
    @ApiResponse(responseCode = "200", description = "저장 후 updated_at. 변경이 없으면 기존 시각 유지",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidDocs.GuidBodiesUpdateEnvelope.class)))
    @ApiResponse(responseCode = "409", description = "GUID_BODY_CONFLICT 수정 시각 불일치",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "400", description = "잘못된 위치, 형식 또는 한도 초과",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "가이드 또는 지정한 첨부나 사본이 없음",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "500", description = "등록 파일 누락 또는 저장소 처리 실패",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo updateImage(long documentId, GuidImageRequest req);

    /**
     * 가이드 이미지 삭제
     *
     * @param documentId 가이드 식별자
     * @param req 저장 위치와 수정 조건
     * @return 저장된 수정 시각
     */
    @Operation(summary = "가이드 이미지 삭제", description = "이미지 자리를 비우고 이전 버전 복원에 필요한 PNG는 가이드 삭제까지 보관합니다.")
    @ApiResponse(responseCode = "200", description = "저장 후 updated_at. 변경이 없으면 기존 시각 유지",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidDocs.GuidBodiesUpdateEnvelope.class)))
    @ApiResponse(responseCode = "409", description = "GUID_BODY_CONFLICT 수정 시각 불일치",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "400", description = "잘못된 위치, 형식 또는 한도 초과",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "가이드가 없음",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo deleteImage(long documentId, GuidBlockTargetRequest req);

    /**
     * 가이드 이미지 조회
     *
     * @param documentId 가이드 식별자
     * @param imageId 사본 식별자
     * @return PNG 바이트
     */
    @Operation(summary = "가이드 이미지 조회", description = "현재 가이드 또는 저장된 버전이 보유한 사본만 조회합니다.")
    @ApiResponse(responseCode = "200", description = "PNG 사본",
            content = @Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "400", description = "잘못된 위치, 형식 또는 한도 초과",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "가이드 또는 지정한 첨부나 사본이 없음",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "500", description = "등록 파일 누락 또는 저장소 처리 실패",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class)))
    public byte[] getImage(long documentId, UUID imageId);
}
