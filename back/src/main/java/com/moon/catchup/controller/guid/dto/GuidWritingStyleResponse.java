package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidWritingStyleVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 선택한 문체 소스 식별자와 직접 입력값을 전달한다. */
@Getter
@Schema(description = "선택한 문체 소스 식별자와 직접 입력값")
public final class GuidWritingStyleResponse {
    /** 선택한 문체 소스 식별자. 선택값이 없으면 null */
    @JsonProperty("source_id")
    @Schema(description = "선택한 문체 소스 식별자. 선택값이 없으면 null", nullable = true)
    private final Long sourceId;

    /** 직접 입력한 문체. 입력값이 없으면 null */
    @JsonProperty("direct_input")
    @Schema(description = "직접 입력한 문체. 입력값이 없으면 null", nullable = true)
    private final String directInput;

    /**
     * 저장된 값을 응답 필드에 담는다.
     *
     * @param vo 저장된 작성 정보
     */
    private GuidWritingStyleResponse(GuidWritingStyleVo vo) {
        this.sourceId = vo.getSourceId();
        this.directInput = vo.getDirectInput();
    }

    /**
     * 저장된 작성 정보로 응답을 만든다.
     *
     * @param vo 저장된 작성 정보
     * @return 변환한 응답
     */
    public static GuidWritingStyleResponse from(GuidWritingStyleVo vo) {
        return new GuidWritingStyleResponse(vo);
    }
}
