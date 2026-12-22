package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.JobAnalysisResponse;
import com.moon.catchup.service.guid.JobMatchingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 가이드에서 명시적으로 요청한 공고 분석을 처리한다. */
@RestController
@RequiredArgsConstructor
public class JobMatchingController implements JobMatchingDocs {
    private final JobMatchingService jobMatchingService;

    /** 블록별 공고 소재 추천 */
    @Override
    @PostMapping("/api/documents/job-matches/{companyId}")
    public ResponseVo analyze(@PathVariable long companyId, @RequestParam(defaultValue = "") String blockTitle) {
        return ResponseVo.buildResponse(JobAnalysisResponse.from(this.jobMatchingService.analyze(companyId, blockTitle)));
    }
}
