package com.moon.catchup.service.source;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.source.ReferenceAnalysisVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.source.SourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 소스 행 잠금으로 원본 변경과 분석 예약, 편집, 결과 적용을 직렬화한다. */
@Service
@RequiredArgsConstructor
@Transactional
public class ReferenceAnalysisServiceImpl implements ReferenceAnalysisService {
    private static final Instant PROCESS_START = ProcessHandle.current().info().startInstant().orElse(Instant.MIN);
    private final SourceRepository sourceRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    private SourceEntity reference(long sourceId) {
        SourceEntity source = this.sourceRepository.findForUpdate(sourceId)
                .filter(item -> item.getType() == SourceType.REFERENCE)
                .orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
        // 로컬 실행기가 재시작된 경우 이전 프로세스의 작업은 사용자 요청으로만 다시 시작한다.
        if ("RUNNING".equals(source.getAnalysisStatus()) && source.getAnalysisRequestedAt() != null
                && source.getAnalysisRequestedAt().isBefore(PROCESS_START)) {
            source.finishAnalysis("FAILED", null, null);
        }
        return source;
    }

    /**
     * 레퍼런스 분석 조회
     * <p>같은 규격에서는 조회로 재시도하지 않는다. 이전 규격은 새 분석을 예약한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Override
    public ReferenceAnalysisVo get(long sourceId) {
        SourceEntity source = reference(sourceId);
        if (source.getAnalysisVersion() != null && source.getAnalysisVersion() != ReferenceAnalysisWorker.VERSION) {
            ReferenceAnalysisWorker.schedule(source, true, this.applicationEventPublisher);
        }
        return ReferenceAnalysisVo.from(source);
    }

    /**
     * 레퍼런스 분석 편집
     * <p>진행 중이거나 실패해도 수동 편집본을 저장한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @param edit 다섯 항목의 전체 편집본
     * @return 현재 분석 상태 및 결과
     */
    @Override
    public ReferenceAnalysisVo update(long sourceId, Map<String, String> edit) {
        SourceEntity source = reference(sourceId);
        source.updateAnalysisEdit(edit);
        return ReferenceAnalysisVo.from(source);
    }

    /**
     * 레퍼런스 재분석
     * <p>진행 중이면 중복 호출하지 않는다. 성공한 편집본은 유지한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Override
    public ReferenceAnalysisVo retry(long sourceId) {
        SourceEntity source = reference(sourceId);
        if (!"RUNNING".equals(source.getAnalysisStatus())) {
            ReferenceAnalysisWorker.schedule(source, false, this.applicationEventPublisher);
        }
        return ReferenceAnalysisVo.from(source);
    }

    /**
     * 레퍼런스 분석 결과 적용
     * <p>조회한 작업의 성공 결과로 편집본을 교체한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @param job 적용할 분석 작업 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Override
    public ReferenceAnalysisVo apply(long sourceId, UUID job) {
        SourceEntity source = reference(sourceId);
        if (!job.equals(source.getAnalysisJob()) || !"READY".equals(source.getAnalysisStatus())
                || source.getAnalysisEdit() == null) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        source.updateAnalysisEdit(null);
        return ReferenceAnalysisVo.from(source);
    }
}
