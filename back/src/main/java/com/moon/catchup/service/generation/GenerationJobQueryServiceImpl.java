package com.moon.catchup.service.generation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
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

/** 로그인 사용자와 접수 당시 요청자가 일치하는 작업만 공개한다. */
@Service
@RequiredArgsConstructor
public class GenerationJobQueryServiceImpl implements GenerationJobQueryService {
    private final AiConnectionCredentialRepository aiConnectionCredentialRepository;
    private final GenerationJobRepository generationJobRepository;

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public GenerationJobStatusVo getStatus(UUID jobId) {
        return this.getRequesterId()
                .flatMap(requesterId -> this.generationJobRepository.findByJobIdAndRequesterId(jobId, requesterId))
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
        UUID requesterId = CurrentUser.id();
        if (requesterId != null) return Optional.of(requesterId);
        return this.aiConnectionCredentialRepository.loadInstallation().map(AiInstallationConnectionVo::getLocalUserId);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public long getLastEventId(UUID requesterId) {
        requireRequester(requesterId);
        return this.generationJobRepository.getLastEventId(requesterId);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public List<GenerationJobSummaryVo> getChanges(UUID requesterId, long after) {
        requireRequester(requesterId);
        return this.generationJobRepository.getChanges(requesterId, after, PageRequest.of(0, EVENT_BATCH_SIZE));
    }

    /**
     * 다른 사용자에게 발급된 재연결 순번과 상태를 조회하지 못하게 한다.
     * @param requesterId 연결을 열 때 확인한 요청자
     */
    private static void requireRequester(UUID requesterId) {
        UUID account = CurrentUser.id();
        if (account != null && !account.equals(requesterId)) throw new ApiException(ErrorCode.GENERATION_JOB_NOT_FOUND);
    }
}
