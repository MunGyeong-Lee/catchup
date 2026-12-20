package com.moon.catchup.controller.generation;

import java.util.UUID;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.generation.dto.GenerationJobStatusResponse;
import com.moon.catchup.domain.generation.GenerationJobStatusVo;
import com.moon.catchup.service.generation.GenerationJobQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** 로그인 사용자가 요청한 생성 작업의 상태와 결과를 반환한다. */
@RestController
@RequiredArgsConstructor
public class GenerationJobStatusController implements GenerationJobStatusDocs {
    private final GenerationJobQueryService generationJobQueryService;

    /** 생성 작업 상태 조회. {@inheritDoc} */
    @Override
    @GetMapping("/api/generation-jobs/{jobId}")
    public ResponseVo getStatus(@PathVariable UUID jobId) {
        GenerationJobStatusVo status = this.generationJobQueryService.getStatus(jobId);
        return ResponseVo.buildResponse(GenerationJobStatusResponse.from(status));
    }
}
