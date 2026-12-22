package com.moon.catchup.domain.generation;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import lombok.Getter;

/** 생성에 사용할 가이드 기준 시각, 대상별 작성 입력과 다른 작성 위치의 참고 문맥을 보관한다. */
@Getter
public final class GenerationInputVo {
    private final long documentId;
    private final GuidType guidType;
    private final String title;
    private final Instant requestedDocumentUpdatedAt;
    private final List<GenerationTargetInputVo> targetList;
    private final List<GenerationContextVo> contextList;
    private final boolean selected;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final PortfolioInputVo portfolio;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final RegenerationMode regenerationMode;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private final String instructions;

    /**
     * 가이드 메타데이터와 검증된 대상 및 문맥 목록을 복사한다.
     * @param documentId 가이드 식별자
     * @param guidType 가이드 유형
     * @param title 가이드 제목
     * @param requestedDocumentUpdatedAt 입력을 복사한 가이드 수정 시각
     * @param targetList {@link GenerationTargetInputVo 생성 대상 입력} 목록
     * @param regenerationMode 변경 허용 범위 또는 최초 생성이면 null
     * @param instructions 재생성 추가 지침
     * @param portfolio 자유 배치 포트폴리오 설정 또는 null
     * @param selected 부분 재생성 여부. 이전 스냅샷이면 문맥 유무로 추론한다.
     * @param contextList 다른 작성 위치의 {@link GenerationContextVo 문맥} 목록
     */
    @JsonCreator
    private GenerationInputVo(
            @JsonProperty("documentId") long documentId,
            @JsonProperty("guidType") GuidType guidType,
            @JsonProperty("title") String title,
            @JsonProperty("requestedDocumentUpdatedAt") Instant requestedDocumentUpdatedAt,
            @JsonProperty("targetList") List<GenerationTargetInputVo> targetList,
            @JsonProperty("contextList") List<GenerationContextVo> contextList,
            @JsonProperty("selected") Boolean selected,
            @JsonProperty("portfolio") PortfolioInputVo portfolio,
            @JsonProperty("regenerationMode") RegenerationMode regenerationMode,
            @JsonProperty("instructions") String instructions) {
        this.regenerationMode = regenerationMode;
        this.instructions = instructions == null ? "" : instructions.strip();
        this.portfolio = portfolio;
        this.documentId = documentId;
        this.guidType = guidType;
        this.title = title;
        this.requestedDocumentUpdatedAt = requestedDocumentUpdatedAt;
        this.targetList = List.copyOf(targetList);
        this.contextList = List.copyOf(contextList);
        this.selected = selected == null ? !contextList.isEmpty() : selected;
    }

    /**
     * 저장된 가이드와 검증된 작성 입력을 하나의 불변 복사본으로 묶는다.
     * @param guid 동일 저장 상태에서 복원한 가이드
     * @param targetList 가이드 순서로 정렬된 생성 대상 입력
     * @param contextList 가이드 순서로 정렬된 참고 문맥
     * @return 생성 입력 복사본
     */
    public static GenerationInputVo of(GuidVo guid, List<GenerationTargetInputVo> targetList,
                                       List<GenerationContextVo> contextList) {
        return of(guid, targetList, contextList, !contextList.isEmpty());
    }

    /**
     * 모든 문단을 선택한 부분 재생성도 전체 생성과 구분해 복사한다.
     * @param guid 저장된 가이드
     * @param targetList 생성 대상
     * @param contextList 미선택 문맥
     * @param selected 부분 재생성 여부
     * @return 생성 입력 복사본
     */
    public static GenerationInputVo of(GuidVo guid, List<GenerationTargetInputVo> targetList,
                                       List<GenerationContextVo> contextList, boolean selected) {
        return new GenerationInputVo(guid.getGuidId(), guid.getGuidType(), guid.getTitle(), guid.getUpdatedAt(),
                targetList, contextList, selected, null, null, null);
    }

    /**
     * 문서 전체의 구성과 선택 영역을 접수 시점에 고정한다.
     * @param portfolio 포트폴리오의 설계 입력
     * @return 기존 대상과 참고 문맥을 유지한 스냅샷
     */
    public GenerationInputVo withPortfolio(PortfolioInputVo portfolio) {
        return new GenerationInputVo(this.documentId, this.guidType, this.title, this.requestedDocumentUpdatedAt,
                this.targetList, this.contextList, this.selected, portfolio, this.regenerationMode, this.instructions);
    }

    /**
     * 선택한 변경 범위와 추가 지침을 생성 입력에 고정한다.
     * @param mode 검증한 재생성 범위
     * @param instructions 추가 지침
     * @return 재생성용 입력
     */
    public GenerationInputVo withRegeneration(RegenerationMode mode, String instructions) {
        return new GenerationInputVo(this.documentId, this.guidType, this.title, this.requestedDocumentUpdatedAt,
                this.targetList, this.contextList, this.selected, this.portfolio, mode, instructions);
    }

    /**
     * 단일 보완 대상만 교체하며 기존 문맥과 배치 권한을 유지한다.
     * @param target 답변을 반영한 선택 위치
     * @return 새 작업 입력
     */
    public GenerationInputVo withClarifiedTarget(GenerationTargetInputVo target) {
        return new GenerationInputVo(this.documentId, this.guidType, this.title, this.requestedDocumentUpdatedAt,
                List.of(target), this.contextList, true, this.portfolio, this.regenerationMode, this.instructions);
    }
}
