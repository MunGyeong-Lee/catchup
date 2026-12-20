package com.moon.catchup.service.generation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.generation.GenerationJobStatusVo;
import com.moon.catchup.domain.generation.GenerationJobSummaryVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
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

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<GenerationJobSummaryVo> getPage(int pageNumber, int pageSize) {
        if (pageNumber < 1 || pageSize < 1 || pageSize > 100) throw new ApiException(ErrorCode.INVALID_REQUEST);
        PageRequest request = PageRequest.of(pageNumber - 1, pageSize);
        Optional<UUID> requesterId = this.getRequesterId();
        if (requesterId.isEmpty()) return Page.empty(request);
        if (request.getOffset() > Integer.MAX_VALUE) {
            return new PageImpl<>(List.of(), request, this.generationJobRepository.countByRequesterId(requesterId.get()));
        }
        return this.generationJobRepository.getSummaries(requesterId.get(), request);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<UUID> getRequesterId() {
        return this.aiConnectionCredentialRepository.loadInstallation().map(AiInstallationConnectionVo::getLocalUserId);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public long getLastEventId(UUID requesterId) {
        return this.generationJobRepository.getLastEventId(requesterId);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public List<GenerationJobSummaryVo> getChanges(UUID requesterId, long after) {
        return this.generationJobRepository.getChanges(requesterId, after, PageRequest.of(0, EVENT_BATCH_SIZE));
    }
}
