package com.moon.catchup.domain.generation;

import java.time.Instant;
import java.util.List;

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

    /**
     * 가이드 메타데이터와 검증된 대상 및 문맥 목록을 복사한다.
     * @param guid 복원한 가이드
     * @param targetList {@link GenerationTargetInputVo 생성 대상 입력} 목록
     * @param contextList 다른 작성 위치의 {@link GenerationContextVo 문맥} 목록
     */
    private GenerationInputVo(GuidVo guid, List<GenerationTargetInputVo> targetList,
                              List<GenerationContextVo> contextList) {
        this.documentId = guid.getGuidId();
        this.guidType = guid.getGuidType();
        this.title = guid.getTitle();
        this.requestedDocumentUpdatedAt = guid.getUpdatedAt();
        this.targetList = List.copyOf(targetList);
        this.contextList = List.copyOf(contextList);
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
        return new GenerationInputVo(guid, targetList, contextList);
    }
}
