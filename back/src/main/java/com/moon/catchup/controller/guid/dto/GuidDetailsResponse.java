package com.moon.catchup.controller.guid.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 가이드 상세 조회의 공통 필드를 전달한다. */
@Getter
@Schema(description = "가이드 유형별 상세 조회 응답", discriminatorProperty = "guid_type",
        oneOf = {GridGuidDetailsResponse.class, CoverLetterGuidDetailsResponse.class},
        discriminatorMapping = {
                @DiscriminatorMapping(value = "RESUME", schema = GridGuidDetailsResponse.class),
                @DiscriminatorMapping(value = "CAREER_DESCRIPTION", schema = GridGuidDetailsResponse.class),
                @DiscriminatorMapping(value = "PORTFOLIO", schema = GridGuidDetailsResponse.class),
                @DiscriminatorMapping(value = "COVER_LETTER", schema = CoverLetterGuidDetailsResponse.class)
        })
public abstract sealed class GuidDetailsResponse permits GridGuidDetailsResponse, CoverLetterGuidDetailsResponse {
    /** 사본에서 반영을 기다리는 사실 소스 */
    @JsonProperty("changed_facts")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @Schema(description = "개별 검토가 필요한 사실 소스 ID와 현재 수정 시각. 삭제된 소스는 제외")
    private final Map<Long, Instant> changedFacts;

    /** 독립 사본 여부 */
    @JsonProperty("document_copy")
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    @Schema(description = "지원회사 교체가 가능한 독립 사본이면 true")
    private final boolean documentCopy;

    /** 가이드 식별자 */
    @JsonProperty("guid_id")
    @Schema(description = "가이드 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final long guidId;

    /** 가이드 유형 */
    @JsonProperty("guid_type")
    @Schema(description = "가이드 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    private final GuidType guidType;

    /** 가이드 제목 */
    @Schema(description = "가이드 제목", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String title;

    /** 범위별 설정과 연결 상태 */
    @JsonProperty("writing_settings")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @Schema(description = "personal은 생성 시점의 개인 지침과 즐겨찾기, defaults는 템플릿 사본, overrides는 문서 설정, copies는 표현 참고 분석(linkOnly이면 이름과 분석 제외), "
            + "changed는 변경 ID, detached는 해제된 자료 표시명")
    private final Map<String, Object> writingSettings;

    /** 검토 후 저장한 문서 작성 계획 */
    @JsonProperty("writing_plan")
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @Schema(description = "flow와 위치별 sections. 작성 계획 저장 전에는 생략")
    private final Map<?, ?> writingPlan;

    /** 저장된 가이드 상태 */
    @Schema(description = "저장된 가이드 상태", requiredMode = Schema.RequiredMode.REQUIRED)
    private final GuidStatus status;

    /** 가이드 등록 시각 */
    @JsonProperty("created_at")
    @Schema(description = "등록 시각 (UTC ISO 8601)", type = "string", format = "date-time",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private final Instant createdAt;

    /** 가이드 최종 수정 시각 */
    @JsonProperty("updated_at")
    @Schema(description = "최종 수정 시각 (UTC ISO 8601)", type = "string", format = "date-time",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private final Instant updatedAt;

    /** 저장 순서의 본문 목록 */
    @JsonProperty("bodies")
    @Schema(description = "저장된 본문 목록. 저장한 본문이 없으면 빈 배열", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<GuidBodyResponse> bodies;

    /**
     * 저장된 가이드의 공통 필드를 초기화한다.
     *
     * @param guid 조회한 가이드
     */
    protected GuidDetailsResponse(GuidVo guid) {
        this.changedFacts = guid.getChangedFacts();
        this.documentCopy = guid.isDocumentCopy();
        this.guidId = guid.getGuidId();
        this.guidType = guid.getGuidType();
        this.title = guid.getTitle();
        this.writingPlan = guid.getWritingPlan();
        this.writingSettings = guid.getWritingSettings();
        this.status = guid.getStatus();
        this.createdAt = guid.getCreatedAt();
        this.updatedAt = guid.getUpdatedAt();
        this.bodies = guid.getBodyList().stream()
                .map(body -> GuidBodyResponse.from(body, guid.getGuidType()))
                .toList();
    }

    /**
     * 저장된 콘텐츠의 레이아웃에 맞는 상세 응답을 만든다.
     *
     * @param guid 메타데이터와 복원된 콘텐츠를 담은 조회용 가이드
     * @return 레이아웃별 가이드 상세 응답
     */
    public static GuidDetailsResponse from(GuidVo guid) {
        return switch (guid.getContent()) {
            case GridGuidContentVo content -> GridGuidDetailsResponse.from(guid, content);
            case CoverLetterGuidContentVo content -> CoverLetterGuidDetailsResponse.from(guid, content);
        };
    }
}
