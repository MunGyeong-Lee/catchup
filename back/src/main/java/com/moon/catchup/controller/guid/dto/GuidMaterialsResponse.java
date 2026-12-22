package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 선택한 소재 소스 식별자와 직접 입력값을 전달한다. */
@Getter
@Schema(description = "선택한 소재 소스 식별자와 직접 입력값")
public final class GuidMaterialsResponse {
    /** 지원회사 식별자 */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonProperty("company_id")
    @Schema(description = "지원회사 식별자")
    private final Long companyId;

    /** 선택한 추천 소재 식별자. source_ids의 부분집합 */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonProperty("recommended_ids")
    @Schema(description = "선택한 추천 소재 식별자. source_ids의 부분집합")
    private final List<Long> recommendedIds;

    /** 추천에서 제외한 사실 소스 식별자 */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonProperty("excluded_source_ids")
    @Schema(description = "추천에서 제외한 사실 소스 식별자")
    private final List<Long> excludedIds;

    /** 저장 순서의 소재 소스 식별자 목록. 선택한 소스가 없으면 빈 배열 */
    @JsonProperty("source_ids")
    @Schema(description = "저장 순서의 소재 소스 식별자 목록. 선택한 소스가 없으면 빈 배열", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<Long> sourceIdList;

    /** 직접 입력한 소재. 입력값이 없으면 null */
    @JsonProperty("direct_input")
    @Schema(description = "직접 입력한 소재. 입력값이 없으면 null", nullable = true)
    private final String directInput;

    /**
     * 저장된 값을 응답 필드에 담는다.
     *
     * @param vo 저장된 작성 정보
     */
    private GuidMaterialsResponse(GuidMaterialsVo vo) {
        this.sourceIdList = vo.getSourceIdList();
        this.companyId = vo.getCompanyId();
        this.recommendedIds = vo.getRecommendedIds();
        this.excludedIds = vo.getExcludedIds();
        this.directInput = vo.getDirectInput();
    }

    /**
     * 저장된 작성 정보로 응답을 만든다.
     *
     * @param vo 저장된 작성 정보
     * @return 변환한 응답
     */
    public static GuidMaterialsResponse from(GuidMaterialsVo vo) {
        return new GuidMaterialsResponse(vo);
    }
}
