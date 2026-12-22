package com.moon.catchup.controller.generation.dto;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 기존 작업과 보완할 소스 한 건을 지정한다. */
@Getter
@Schema(description = "선택 위치의 누락 사실 보완")
public final class SourceClarificationRequest {
    /** 질문을 표시한 작업 */
    @JsonProperty("job_id")
    @Schema(description = "같은 문서의 성공 작업 UUID")
    @NotNull
    private UUID jobId;

    /** 질문 대상 */
    @JsonProperty
    @Schema(description = "해당 위치에 선택한 소스 ID")
    @NotNull
    @Positive
    private Long sourceId;

    /** 필드별 답변과 원본 저장 여부 */
    @JsonProperty("answers")
    @Schema(description = "중복 없는 누락 필드 답변 1~5개")
    @NotNull
    @Size(min = 1, max = 5)
    private List<@NotNull @Valid SourceAnswerRequest> answerList;
}
