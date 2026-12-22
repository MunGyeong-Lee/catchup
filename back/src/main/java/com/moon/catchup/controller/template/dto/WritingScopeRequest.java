package com.moon.catchup.controller.template.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 범위 내에서 명시적으로 선택한 작성 조건을 받는다. */
@Getter
@Schema(description = "문서 위치, 문서 전체, 템플릿 위치, 템플릿 전체, 개인 기본값, AI 순으로 필드마다 상속")
public class WritingScopeRequest {
    /** 작성 규칙 */
    @Schema(description = "작성 규칙. 빈 문자열은 상속 해제")
    private String rules;

    /** 문체 */
    @Schema(description = "표현 문체")
    private String tone;

    /** 디자인 지침 */
    @Schema(description = "디자인 방향. 빈 문자열은 상속 해제")
    private String design;

    /** 제외 표현 */
    @Schema(description = "사용하지 않을 표현. 빈 문자열은 상속 해제")
    private String exclusions;

    /** 분량 */
    @Schema(description = "목표 분량")
    private String length;

    /** AI 작성 여부 */
    @Schema(description = "false는 생성에서 제외, 생략은 상속")
    private Boolean ai;

    /** 자료명과 분석 사본 제외 여부 */
    @Schema(description = "자동 설계 시 전체 설정에 true를 지정해 이름과 분석 없이 참조만 유지", defaultValue = "false")
    private boolean linkOnly;

    /** 레퍼런스 식별자 */
    @Schema(description = "소유한 REFERENCE ID 목록. 빈 배열은 상속 해제")
    private List<Long> references;
}
