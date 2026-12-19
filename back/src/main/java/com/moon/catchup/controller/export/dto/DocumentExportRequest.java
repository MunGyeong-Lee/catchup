package com.moon.catchup.controller.export.dto;

import java.util.List;
import java.util.Map;

import com.moon.catchup.controller.guid.dto.GuidBodyUpdateRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 저장 데이터에 반영하지 않는 미리보기와 선택 다운로드 요청을 받는다. */
@Getter
@Schema(description = "문서 출력 설정과 임시 본문")
public final class DocumentExportRequest {
    /** 결과 파일 형식 */
    @Schema(description = "출력 형식", allowableValues = {"PDF", "JPG", "DOCX"}, requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Pattern(regexp = "PDF|JPG|DOCX")
    private String format;

    /** 미리보기 여부 */
    @Schema(description = "PDF 미리보기에서만 초과 영역을 잘라 표시", defaultValue = "false")
    private Boolean preview;

    /** 원본 문서의 페이지 번호 목록 */
    @Schema(description = "1부터 시작하는 고유 페이지 번호, 생략하면 전체. 출력은 원본 순서")
    @Size(min = 1)
    private List<@NotNull @Positive Integer> pages;

    /** JPG 해상도 */
    @Schema(description = "JPG 출력 해상도", allowableValues = {"150", "300"}, defaultValue = "150")
    private Integer dpi;

    /** 다운로드 파일명 */
    @Schema(description = "확장자를 뺀 파일명, 생략하면 문서 제목", maxLength = 60)
    @Size(max = 60)
    @Pattern(regexp = ".*\\S.*")
    private String filename;

    /** 출력에만 적용할 임시 디자인 */
    @Schema(description = "디자인 내부 orientation은 PORTRAIT 또는 LANDSCAPE로 변경 가능. 1부터 시작하는 페이지 번호와 그리드 페이지 디자인. 원본에는 저장하지 않음")
    private Map<@Positive Integer, @NotNull Map<String, Object>> designs;

    /** 출력에만 적용할 임시 본문 */
    @Schema(description = "원문을 대체할 블록 또는 문단 목록. 생략한 위치는 저장된 본문을 사용")
    private List<@NotNull @Valid GuidBodyUpdateRequest> bodies;
}
