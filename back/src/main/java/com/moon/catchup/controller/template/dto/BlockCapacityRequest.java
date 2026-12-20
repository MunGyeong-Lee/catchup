package com.moon.catchup.controller.template.dto;

import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 개별 블록의 가용 너비·높이와 콘텐츠를 받는다. */
@Getter
@Schema(description = "원본 파일과 소재가 필요하지 않은 블록 분량 검사")
public final class BlockCapacityRequest {
    /** 여백 안쪽 블록의 치수와 작성 정보 */
    @Schema(description = "width와 height(mm), style, content 및 areas. 비율은 1~100 정수 가중치")
    @NotEmpty
    private Map<String, Object> block;

    /** 페이지에서 상속할 공통 서식 */
    @Schema(description = "본문 글자 크기와 카드 간격 등 공통 서식. 기본 서식은 빈 객체")
    @NotNull
    private Map<String, Object> commonStyle;
}
