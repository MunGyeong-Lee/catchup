package com.moon.catchup.controller.source;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.source.dto.ReferenceAnalysisRequest;
import com.moon.catchup.controller.source.dto.ReferenceAnalysisResponse;
import com.moon.catchup.domain.source.ReferenceAnalysisVo;
import com.moon.catchup.service.source.ReferenceAnalysisService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 레퍼런스 분석 및 수동 편집 API를 제공한다. */
@RestController
@RequestMapping("/api/sources/{sourceId}/analysis")
@RequiredArgsConstructor
public class ReferenceAnalysisController implements ReferenceAnalysisDocs {
    private final ReferenceAnalysisService referenceAnalysisService;

    /**
     * 레퍼런스 분석 조회
     * <p>같은 규격에서는 조회로 재시도하지 않는다. 이전 규격은 새 분석을 예약한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Override
    @GetMapping
    public ResponseVo get(@PathVariable long sourceId) {
        ReferenceAnalysisVo analysis = this.referenceAnalysisService.get(sourceId);
        return ResponseVo.buildResponse(ReferenceAnalysisResponse.from(analysis));
    }

    /**
     * 레퍼런스 분석 편집
     * <p>진행 중이거나 실패해도 수동 편집본을 저장한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @param req 다섯 항목의 전체 편집본
     * @return 현재 분석 상태 및 결과
     */
    @Override
    @PutMapping
    public ResponseVo update(@PathVariable long sourceId, @Valid @RequestBody ReferenceAnalysisRequest req) {
        Map<String, String> edit = Map.of("layout", req.getLayout(), "style", req.getStyle(),
                "sequence", req.getSequence(), "size", req.getSize(), "color", req.getColor());
        ReferenceAnalysisVo analysis = this.referenceAnalysisService.update(sourceId, edit);
        return ResponseVo.buildResponse(ReferenceAnalysisResponse.from(analysis));
    }

    /**
     * 레퍼런스 재분석
     * <p>진행 중이면 중복 호출하지 않는다. 성공한 편집본은 유지한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Override
    @PostMapping("/retry")
    public ResponseVo retry(@PathVariable long sourceId) {
        ReferenceAnalysisVo analysis = this.referenceAnalysisService.retry(sourceId);
        return ResponseVo.buildResponse(ReferenceAnalysisResponse.from(analysis));
    }

    /**
     * 레퍼런스 분석 결과 적용
     * <p>조회한 작업의 성공 결과로 편집본을 교체한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @param job 적용할 분석 작업 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Override
    @PostMapping("/apply")
    public ResponseVo apply(@PathVariable long sourceId, @RequestParam UUID job) {
        ReferenceAnalysisVo analysis = this.referenceAnalysisService.apply(sourceId, job);
        return ResponseVo.buildResponse(ReferenceAnalysisResponse.from(analysis));
    }
}
