package com.moon.catchup.service.generation;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationJobStatusVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 서버에 저장된 설치 사용자와 접수 당시 요청자가 일치하는 작업만 공개한다. */
@Service
@RequiredArgsConstructor
public class GenerationJobQueryServiceImpl implements GenerationJobQueryService {
    private final AiConnectionCredentialRepository aiConnectionCredentialRepository;
    private final GenerationJobRepository generationJobRepository;

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public GenerationJobStatusVo getStatus(UUID jobId) {
        return this.aiConnectionCredentialRepository.loadInstallation()
                .flatMap(installation -> this.generationJobRepository.findById(jobId)
                        .filter(job -> installation.getLocalUserId().equals(job.getRequesterId())))
                .map(GenerationJobStatusVo::from)
                .orElseThrow(() -> new ApiException(ErrorCode.GENERATION_JOB_NOT_FOUND));
    }
}
