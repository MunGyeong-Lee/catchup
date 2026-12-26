package com.moon.catchup.controller.document.dto;

import java.util.Map;

import com.moon.catchup.domain.document.DocumentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;

/** 자유배치 템플릿 등록·수정 입력을 받는다. */
@Getter
@Schema(description = "자유배치 템플릿 등록·수정 요청")
public final class DocumentTemplateRequest {
    /** 템플릿 제목 */
    @Schema(description = "템플릿 제목")
    @NotBlank
    private String title;

    /** 자기소개서를 제외한 문서 유형 */
    @Schema(description = "자기소개서를 제외한 문서 유형")
    @NotNull
    private DocumentType documentType;

    /** schemaVersion 1의 페이지와 블록 배열, A4 여백 안쪽 mm 좌표, 색상과 글꼴 및 빈 표 */
    @Schema(description = "schemaVersion 1의 페이지와 블록 배열, A4 여백 안쪽 mm 좌표, 색상과 글꼴 및 빈 표")
    @NotNull
    private Map<String, Object> structure;

    /** 수정·삭제 시 확인하는 버전 */
    @Schema(description = "수정·삭제 시 확인하는 버전")
    @PositiveOrZero
    private Long revision;
}
