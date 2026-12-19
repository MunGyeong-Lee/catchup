package com.moon.catchup.controller.template.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 교체할 그리드형 페이지와 블록 배치를 받는다. */
@Getter
@Schema(description = "그리드형 템플릿 수정 구조")
public final class GridTemplateStructureUpdateRequest {
    /** 교체할 전체 페이지 목록 */
    @JsonProperty
    @Schema(description = "페이지 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "필수 입력 항목입니다.")
    private List<@NotNull(message = "필수 입력 항목입니다.") @Valid Page> pages;


    /** 그리드형 페이지의 용지 방향과 블록 목록을 받는다. */
    @Getter
    @Schema(name = "GridTemplatePageUpdateRequest")
    public static final class Page {
        /** A4 용지 방향 */
        @JsonProperty
        @Schema(description = "A4 용지 방향", defaultValue = "PORTRAIT")
        private TemplatePageOrientation orientation;

        /** 페이지 여백과 배경, 공통 서식 및 블록 식별자별 자유 배치 */
        @JsonProperty
        @Schema(description = "생략하면 그리드 배치. margins(기본 각 15mm), background, commonStyle과 "
                + "blocks[블록 ID]의 여백 안쪽 x, y, width, height(mm), zIndex, style, mode, content, groupId를 지정합니다. "
                + "자유 배치는 겹칠 수 있으며 기존 placement는 호환을 위해 유지합니다. "
                + "TEXT의 runs는 연결 시 text와 일치해야 하며 글자 크기 6~72pt, 줄 간격 100~300%를 지원합니다. "
                + "DIVIDER 두께는 0.5~10pt입니다. 이미지 블록의 photo는 PNG/JPEG 원본 src와 "
                + "맞춤, 정렬, 회전, 반전, 확대, 이동 및 투명도 정보를 저장합니다.")
        private Map<String, Object> design;

        /** 이 페이지에 배치할 블록 목록 */
        @JsonProperty
        @Schema(description = "페이지에 배치할 블록 목록", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "필수 입력 항목입니다.")
        private List<@NotNull(message = "필수 입력 항목입니다.") @Valid Block> blocks;
    }

    /** 그리드형 블록의 식별자, 유형, 선택 제목과 배치를 받는다. */
    @Getter
    @Schema(name = "GridTemplateBlockUpdateRequest")
    public static final class Block {
        /** 템플릿 내 고유 블록 식별자 */
        @JsonProperty
        @Schema(description = "블록 식별자", requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
        @NotNull(message = "필수 입력 항목입니다.")
        private Integer id;

        /** 블록 유형 */
        @JsonProperty
        @Schema(description = "블록 유형", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "블록 유형을 선택해 주세요.")
        private TemplateBlockType type;

        /** 블록의 선택 제목 */
        @JsonProperty
        @Schema(description = "블록의 선택 제목")
        private String title;

        /** 그리드에서 블록의 시작 위치와 크기 */
        @JsonProperty
        @Schema(description = "블록의 시작 위치와 크기", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "필수 입력 항목입니다.")
        @Valid
        private Placement placement;
    }

    /** 그리드형 블록의 시작 위치와 행·열 범위를 받는다. */
    @Getter
    @Schema(name = "GridTemplateBlockPlacementUpdateRequest")
    public static final class Placement {
        /** 1부터 시작하는 행 번호 */
        @JsonProperty
        @Schema(description = "블록의 시작 행", requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
        @NotNull(message = "필수 입력 항목입니다.")
        private Integer row;

        /** 1부터 시작하는 열 번호 */
        @JsonProperty
        @Schema(description = "블록의 시작 열", requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
        @NotNull(message = "필수 입력 항목입니다.")
        private Integer column;

        /** 블록이 가로로 차지하는 열 수 */
        @JsonProperty("column_span")
        @Schema(description = "블록이 차지하는 열 수", requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
        @NotNull(message = "필수 입력 항목입니다.")
        private Integer columnSpan;

        /** 블록이 세로로 차지하는 행 수. 생략하면 한 행이다. */
        @JsonProperty("row_span")
        @Schema(description = "블록이 차지하는 행 수", requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                defaultValue = "1", minimum = "1")
        @NotNull(message = "필수 입력 항목입니다.")
        private Integer rowSpan = 1;
    }
}
