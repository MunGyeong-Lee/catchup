package com.moon.catchup.controller.document.dto;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;

/** 문서 저장 및 복사 정보를 전달한다. */
@Getter
@Schema(description = "문서 저장 및 복사")
public final class DocumentSaveRequest {
    /** 문서 제목 */
    @Schema(description = "문서 제목")
    @NotBlank
    private String title;

    /** 저장 기준 버전 */
    @Schema(description = "저장 기준 버전")
    @NotNull
    @PositiveOrZero
    private Long revision;

    /** 템플릿 출처, null이면 연결 해제 */
    @Schema(description = "템플릿 출처, null이면 연결 해제")
    @Positive
    private Long templateId;

    /** schemaVersion 1의 pages 또는 questions 본문 */
    @Schema(description = "schemaVersion 1의 pages 또는 questions 본문")
    @NotNull
    private Map<String, Object> content;

    /** 연결 순서대로 나열한 소스 식별자 */
    @Schema(description = "연결 순서대로 나열한 소스 식별자")
    @NotNull
    private List<@NotNull @Positive Long> sourceIds;
}
