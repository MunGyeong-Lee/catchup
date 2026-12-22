package com.moon.catchup.controller.source.dto;

import java.util.List;
import java.util.Objects;

import com.moon.catchup.domain.source.SourceEditVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 레퍼런스 소스의 상세 정보를 전달한다. */
@Getter
@Schema(description = "레퍼런스 소스 상세 응답")
public final class ReferenceResponse extends SourceResponse {
    @Schema(description = "참고 본문")
    private final String content;

    @Schema(description = "저장한 참고 범위")
    private final List<String> referenceScopes;

    /**
     * 저장된 레퍼런스 입력값을 응답 필드에 담는다.
     *
     * @param edit 저장된 소스 상세와 첨부 요약
     */
    public ReferenceResponse(SourceEditVo edit) {
        super(edit);
        this.referenceScopes = edit.getDetails().getReferenceScopes();
        this.content = Objects.toString(edit.getDetails().getFields().get("content"), null);
    }
}
