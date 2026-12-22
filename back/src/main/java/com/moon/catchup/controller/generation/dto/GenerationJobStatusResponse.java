package com.moon.catchup.controller.generation.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.generation.GenerationEvidenceVo;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationJobStatusVo;
import com.moon.catchup.domain.generation.GenerationQualityVo;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** 접수 대상과 현재 실행 상태에 해당하는 공개 필드만 전달한다. */
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "생성 작업 상태", requiredProperties = {
        "job_id", "document_id", "requested_document_updated_at", "targets", "status"})
public final class GenerationJobStatusResponse {
    @JsonProperty("job_id")
    @Schema(description = "접수 시 발급한 작업 UUID")
    private final UUID jobId;

    @JsonProperty("document_id")
    @Schema(description = "생성 요청 가이드 ID")
    private final long documentId;

    @JsonProperty("requested_document_updated_at")
    @Schema(description = "입력 복사 당시 가이드의 UTC 수정 시각")
    private final Instant requestedDocumentUpdatedAt;

    @Schema(description = "접수 당시 가이드 순서의 대상 목록")
    private final List<Target> targets;

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @Schema(description = "문제가 발견된 위치별 원인과 보정 결과. 정상 작업과 이전 작업은 생략")
    private final List<Quality> quality;

    @Schema(description = "작업 실행 상태")
    private final GenerationJobStatus status;

    @Schema(description = "SUCCEEDED일 때만 포함하는 반영 결과")
    private final Result result;

    @Schema(description = "FAILED일 때만 포함하는 실패 안내")
    private final Failure failure;

    /**
     * 성공 초안을 대상 순서대로 연결하고 상태에 맞지 않는 필드는 생략한다.
     * @param vo 요청자 소유가 확인된 조회 결과
     */
    private GenerationJobStatusResponse(GenerationJobStatusVo vo) {
        this.jobId = vo.getJobId();
        this.documentId = vo.getDocumentId();
        this.requestedDocumentUpdatedAt = vo.getRequestedDocumentUpdatedAt();
        this.targets = vo.getTargetList().stream().map(Target::from).toList();
        this.quality = vo.getEvidenceList() == null ? List.of() : IntStream.range(0, this.targets.size())
                .filter(index -> vo.getEvidenceList().get(index).getQuality() != null)
                .mapToObj(index -> new Quality(this.appliedTarget(vo, index), vo.getEvidenceList().get(index).getQuality()))
                .toList();
        this.status = vo.getStatus();
        this.result = this.status == GenerationJobStatus.SUCCEEDED
                ? new Result(vo.getApplicationStatus(), IntStream.range(0, this.targets.size())
                        .mapToObj(index -> new Draft(this.appliedTarget(vo, index), vo.getDraftContentList().get(index),
                                vo.getEvidenceList() == null ? null : vo.getEvidenceList().get(index),
                                vo.getApplicationStatus() == GenerationJobApplicationStatus.EDIT_CONFLICT
                                        ? List.of() : vo.getQuestionSourceList().get(index)))
                        .toList()) : null;
        this.failure = this.status == GenerationJobStatus.FAILED ? new Failure(vo.getFailureReason()) : null;
    }

    /**
     * 성공적으로 이동한 블록의 출처와 진단은 실제 페이지에 연결한다.
     * @param vo 조회한 작업
     * @param index 접수 대상 순번
     * @return 최종 위치 또는 접수 위치
     */
    private Target appliedTarget(GenerationJobStatusVo vo, int index) {
        Target target = this.targets.get(index);
        Integer page = vo.getEvidenceList() == null ? null : vo.getEvidenceList().get(index).getAppliedPage();
        return page == null || vo.getApplicationStatus() != GenerationJobApplicationStatus.APPLIED
                ? target : Target.from(GenerationTargetVo.ofBlock(page, target.getBlockId()));
    }

    /**
     * 작업 조회 결과를 HTTP 응답 데이터로 변환한다.
     * @param vo 요청자용 작업 상태
     * @return 상태별 공개 결과
     */
    public static GenerationJobStatusResponse from(GenerationJobStatusVo vo) {
        return new GenerationJobStatusResponse(vo);
    }

    /** 가이드 유형에 해당하는 위치 식별자만 전달한다. */
    @Getter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "GenerationStatusTarget", description = "페이지와 블록 또는 문단 위치", requiredProperties = "page_number")
    public static final class Target {
        @JsonProperty("page_number")
        @Schema(description = "1부터 시작하는 페이지 번호")
        private final int pageNumber;
        @JsonProperty("block_id")
        @Schema(description = "그리드 블록 ID")
        private final Integer blockId;
        @JsonProperty("paragraph_id")
        @Schema(description = "자기소개서 문단 ID")
        private final Integer paragraphId;

        private Target(GenerationTargetVo vo) {
            this.pageNumber = vo.getPageNumber();
            this.blockId = vo.getBlockId();
            this.paragraphId = vo.getParagraphId();
        }

        /**
         * 대상 위치를 응답 형식으로 변환한다.
         * @param vo 접수 당시 위치
         * @return 대상 식별자
         */
        public static Target from(GenerationTargetVo vo) {
            return new Target(vo);
        }
    }

    /** 생성 원문을 노출하지 않고 위치와 공개 진단을 전달한다. */
    @Getter
    @Schema(name = "GenerationQuality", description = "위치별 품질 진단")
    public static final class Quality {
        @Schema(description = "검사 위치")
        private final Target target;
        @Schema(description = "처음부터 발견한 문제와 이유")
        private final List<String> detected;
        @Schema(description = "최종 미해결 사유. 해결한 경우 빈 목록")
        private final List<String> remaining;
        @Schema(description = "이 위치의 추가 요청 횟수. 작업 전체 최대 2회", minimum = "0", maximum = "2")
        private final int attempts;

        private Quality(Target target, GenerationQualityVo vo) {
            this.target = target;
            this.detected = vo.getDetected();
            this.remaining = vo.getRemaining();
            this.attempts = vo.getAttempts();
        }
    }

    /** 생성 초안의 반영 상태와 본문을 전달한다. */
    @Getter
    @AllArgsConstructor
    @Schema(name = "GenerationStatusResult", description = "생성 성공 결과",
            requiredProperties = {"application_status", "drafts"})
    public static final class Result {
        @JsonProperty("application_status")
        @Schema(description = "본문 반영, 편집 충돌 또는 근거 부족으로 전부 생략")
        private final GenerationJobApplicationStatus applicationStatus;
        @Schema(description = "대상 순서의 초안 목록")
        private final List<Draft> drafts;
    }

    /** 검증된 본문과 해당 위치를 전달한다. */
    @Getter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "GenerationStatusDraft", description = "대상별 초안", requiredProperties = {"target", "content"})
    public static final class Draft {
        @Schema(description = "생성 대상 위치")
        private final Target target;
        @Schema(description = "검증을 마친 초안 본문")
        private final String content;
        @JsonProperty("source_ids")
        @Schema(description = "접수 당시 해당 위치에 실제로 사용한 본인 사실 소스 ID. 이전 작업은 생략")
        private final List<Long> sourceIds;
        @Schema(description = "확인되지 않아 생략한 항목이 있는지 여부")
        private final Boolean omitted;
        @JsonProperty("source_facts")
        @Schema(description = "소스 ID별로 문장 검증에 사용한 원문. 고정 문구 및 미선택 소스 제외")
        private final Map<Long, String> sourceFacts;

        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        @Schema(description = "선택한 사실 소스별 누락 필드. 답하지 않아도 기존 결과를 유지합니다.")
        private final List<SourceQuestionResponse> questions;

        /**
         * 해당 위치의 초안과 출처만 공개한다.
         * @param target 접수 위치
         * @param content 검증된 본문
         * @param sources 누락 필드가 있는 사실 소스
         * @param evidence 대상별 근거. 이전 작업은 null
         */
        private Draft(Target target, String content, GenerationEvidenceVo evidence,
                      List<GenerationSourceInputVo> sources) {
            this.questions = evidence == null || evidence.getResultUpdatedAt() == null ? List.of()
                    : sources.stream().map(SourceQuestionResponse::from).toList();
            this.target = target;
            this.content = content;
            this.sourceIds = evidence == null ? null : evidence.getSourceIds();
            this.sourceFacts = evidence == null ? null : evidence.getSourceFacts();
            this.omitted = evidence == null ? null : evidence.isOmitted();
        }
    }

    /** 제공자 진단 정보 없이 고정된 실패 안내를 전달한다. */
    @Getter
    @Schema(name = "GenerationStatusFailure", description = "생성 실패 안내", requiredProperties = {"code", "message"})
    public static final class Failure {
        @Schema(description = "공개 실패 분류")
        private final GenerationJobFailureReason code;
        @Schema(description = "분류별 고정 사용자 안내")
        private final String message;

        private Failure(GenerationJobFailureReason code) {
            this.code = code;
            this.message = switch (code) {
                case CONNECTION_UNAVAILABLE -> "생성에 필요한 ChatGPT 연결을 확인해 주세요.";
                case USAGE_LIMIT_REACHED -> "생성 사용 한도에 도달했어요.";
                case GENERATION_FAILED -> "초안을 생성하지 못했어요.";
            };
        }
    }
}
