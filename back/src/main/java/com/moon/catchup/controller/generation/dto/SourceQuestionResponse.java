package com.moon.catchup.controller.generation.dto;

import java.util.List;

import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 답변 대상을 식별할 이름과 누락 필드만 공개한다. */
@Getter
@Schema(description = "생성 위치에 연결된 사실 소스 보완 질문")
public final class SourceQuestionResponse {
    @Schema(description = "소스 식별자")
    private final long sourceId;
    @Schema(description = "생성 당시 소스 이름")
    private final String name;
    @Schema(description = "현재 값이 비어 있는 필드명")
    private final List<String> fields;

    /**
     * 생성 입력에서 질문에 필요한 값만 복사한다.
     * @param source 생성 당시 선택 소스
     */
    private SourceQuestionResponse(GenerationSourceInputVo source) {
        this.sourceId = source.getSourceId();
        this.name = source.getName();
        this.fields = source.getMissingFields();
    }

    /**
     * 누락된 사실의 질문을 만든다.
     * @param source 생성 당시 선택 소스
     * @return 공개 질문
     */
    public static SourceQuestionResponse from(GenerationSourceInputVo source) {
        return new SourceQuestionResponse(source);
    }
}
