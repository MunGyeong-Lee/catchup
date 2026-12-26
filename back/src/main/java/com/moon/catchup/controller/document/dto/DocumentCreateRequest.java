package com.moon.catchup.controller.document.dto;

import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.document.DocumentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 문서 등록 정보를 전달한다. */
@Getter
@Schema(description = "문서 등록")
public final class DocumentCreateRequest {
    /** 문서 제목 */
    @Schema(description = "문서 제목")
    @NotBlank
    private String title;

    /** 문서 유형 */
    @Schema(description = "문서 유형")
    @NotNull
    private DocumentType documentType;

    /** 템플릿 출처, null이면 연결 해제 */
    @Schema(description = "템플릿 출처, null이면 연결 해제")
    @Positive
    private Long templateId;

    /** schemaVersion 1의 pages 또는 questions 본문, 생략 시 템플릿 구조 또는 빈 문서 */
    @Schema(description = "schemaVersion 1의 pages 또는 questions 본문, 생략 시 템플릿 구조 또는 빈 문서")
    private Map<String, Object> content;

    /** 연결 순서대로 나열한 소스 식별자, 생략 시 연결 없음 */
    @Schema(description = "연결 순서대로 나열한 소스 식별자, 생략 시 연결 없음")
    private List<@NotNull @Positive Long> sourceIds;
}
