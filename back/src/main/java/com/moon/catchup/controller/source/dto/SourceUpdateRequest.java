package com.moon.catchup.controller.source.dto;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AccessLevel;
import lombok.Getter;

/** 소스 수정에 필요한 유형, 상세 입력, 제거할 첨부를 받는다. */
@Getter
@Schema(description = "이력, 경험, 자격증 수정 요청")
public final class SourceUpdateRequest {
    private static final Map<String, String> INTERNAL_DETAIL_FIELDS = Map.ofEntries(
            Map.entry("history_type", "historyType"),
            Map.entry("start_month", "startMonth"),
            Map.entry("end_month", "endMonth"),
            Map.entry("related_link", "relatedLink"),
            Map.entry("issued_on", "issuedOn"),
            Map.entry("expires_on", "expiresOn"),
            Map.entry("certificate_number", "certificateNumber"),
            Map.entry("verification_link", "verificationLink"),
            Map.entry("company_name", "companyName"),
            Map.entry("job_title", "jobTitle"),
            Map.entry("ideal_candidate_profile", "idealCandidateProfile"),
            Map.entry("job_description", "jobDescription"));

    /** 저장할 소스 유형 */
    @JsonProperty("source_type")
    @Schema(description = "저장할 소스 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    private String sourceType;

    /** 소스 이름 */
    @JsonProperty
    @Schema(description = "소스 이름", type = "string", requiredMode = Schema.RequiredMode.REQUIRED)
    private Object name;

    /** 저장할 유형별 입력 */
    @Getter(AccessLevel.NONE)
    @JsonProperty
    @Schema(description = "저장할 유형별 입력 전체. 키는 snake_case이며 연월은 YYYY-MM, 날짜는 YYYY-MM-DD 문자열을 사용합니다.",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private Map<String, Object> details;

    /** 제거할 첨부 식별자 목록 */
    @JsonProperty("remove_attachment_ids")
    @JsonSetter(nulls = Nulls.SKIP, contentNulls = Nulls.FAIL)
    @Schema(description = "제거할 첨부 식별자")
    private List<UUID> removeAttachmentIds = List.of();

    /**
     * 수정 요청의 상세 입력 키를 기존 서비스와 저장 모델에서 사용하는 이름으로 변환한다.
     *
     * <p>정의되지 않은 키는 소스 유형별 검증으로 전달한다. 기존 camelCase 이름은
     * 내부 키로 오인되지 않도록 요청 경계에서 거절한다.
     *
     * @return 내부 키를 사용하는 상세 입력. 입력이 없으면 null
     * @throws ApiException 기존 camelCase 상세 입력 키를 보낸 경우
     */
    public Map<String, Object> toDetails() {
        if (this.details == null) {
            return null;
        }
        Map<String, Object> internalDetails = new HashMap<>(this.details.size());
        this.details.forEach((field, value) -> {
            if (INTERNAL_DETAIL_FIELDS.containsValue(field)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("details", "선택한 소스 유형에 해당하는 항목만 입력해 주세요."));
            }
            internalDetails.put(INTERNAL_DETAIL_FIELDS.getOrDefault(field, field), value);
        });
        return internalDetails;
    }
}
