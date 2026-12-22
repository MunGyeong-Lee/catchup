package com.moon.catchup.controller.guid.dto;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 사본에서 명시적으로 변경할 회사와 소재 범위를 받는다. */
@Getter
@Schema(description = "사본 지원회사 변경. 직접 입력과 기존 수동 소재는 유지한다.")
public class CompanyChangeRequest {
    /** 검토한 사본의 수정 시각 */
    @Schema(description = "상세 조회 updated_at")
    @NotNull
    private Instant updatedAt;

    /** 교체 대상 회사 */
    @Schema(description = "변경 전 회사 ID. 미지정 위치만 변경할 때 생략")
    @Positive
    private Long previousCompanyId;

    /** 새 지원회사 */
    @Schema(description = "본인의 지원회사 소스 ID")
    @NotNull
    @Positive
    private Long companyId;

    /** 잠금을 해제한 위치 */
    @Schema(description = "계획 위치 키 목록. 예시 1:b2, 1:p3. 자기소개서 소재는 문항 단위로 공유")
    @NotEmpty
    private List<@NotNull String> positions;

    /** 수락한 추천 */
    @Schema(description = "새 공고에 사용할 사실 소스 ID")
    @NotNull
    private List<@NotNull @Positive Long> accepted;

    /** 제외한 추천 */
    @Schema(description = "사용하지 않을 사실 소스 ID")
    @NotNull
    private List<@NotNull @Positive Long> excluded;
}
