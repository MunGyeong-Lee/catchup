package com.moon.catchup.controller.guid.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 가이드의 템플릿 복사본에 적용할 페이지별 디자인과 본문을 받는다. */
@Getter
@Schema(description = "페이지별 디자인과 변경된 본문의 일괄 저장")
public final class GuidDesignRequest {
    /** 마지막으로 확인한 가이드 수정 시각 */
    @JsonProperty("expected_updated_at")
    @JsonDeserialize(using = GuidBodiesUpdateRequest.UpdatedAtDeserializer.class)
    @Schema(description = "상세 응답의 updated_at", type = "string", format = "date-time")
    @NotNull
    private Instant expectedUpdatedAt;

    /** 원본 페이지 번호별 디자인 */
    @Schema(description = "디자인 내부 orientation은 PORTRAIT 또는 LANDSCAPE로 변경 가능. 1부터 시작하는 페이지 번호를 키로 하는 전체 페이지 디자인. 생략한 페이지 유지. "
            + "블록 content는 문단별 text와 runs, 구분선 또는 카드 항목을 포함하고 photo는 원본과 변환 정보를 보존합니다.")
    @NotEmpty
    private Map<@Positive Integer, @NotEmpty Map<String, Object>> designs;

    /** 함께 저장할 본문 */
    @Schema(description = "같은 변경으로 저장할 그리드 본문. 디자인만 바꾸면 빈 배열")
    @NotNull
    private List<@Valid @NotNull GridGuidBodyItemRequest> bodies;
}
