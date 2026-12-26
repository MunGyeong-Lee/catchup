package com.moon.verification;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.domain.generation.GenerationJobChanged;
import com.moon.catchup.repository.generation.GenerationEventRepository;
import io.swagger.v3.oas.annotations.Hidden;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 브라우저 검증 런처가 명시적으로 등록하는 SSE 후속 이벤트 표본이다.
 * <p>운영 컴포넌트 탐색 범위 밖에 두고 요청에서 계정과 작업 값을 받지 않는다.
 * 작업 큐에 접수하지 않고 저장이 끝난 상태만 삽입한다.
 */
@Hidden
@RestController
public class BrowserGenerationEventController {
    private final JdbcTemplate jdbcTemplate;
    private final GenerationEventRepository generationEventRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    public BrowserGenerationEventController(JdbcTemplate jdbcTemplate, GenerationEventRepository generationEventRepository,
            ApplicationEventPublisher applicationEventPublisher) {
        this.jdbcTemplate = jdbcTemplate;
        this.generationEventRepository = generationEventRepository;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    /** 현재 합성 계정의 완료 이력 한 건을 커밋하고 실제 커밋 후 리스너에 알린다. */
    @PostMapping("/api/test/generation-event")
    @Transactional
    public ResponseVo createGenerationEvent() {
        UserSessionVo session = CurrentUser.session();
        if (session == null || session.getSessionId() == null || session.getEmail() == null
                || !session.getEmail().endsWith("@example.test")) {
            throw new ApiException(ErrorCode.ACCESS_DENIED);
        }
        UUID requesterId = session.getUserId();
        UUID jobId = UUID.randomUUID();
        long eventId = this.generationEventRepository.nextEventId(requesterId);
        this.jdbcTemplate.update("""
                INSERT INTO generation_jobs(job_id, guid_title, requester_id, connection_id,
                       requested_document_updated_at, input_snapshot, target_key, status, application_status,
                       draft_contents, revision, event_id)
                VALUES (?, '브라우저 이벤트 검증', ?, gen_random_uuid(), CURRENT_TIMESTAMP,
                        '{}', '["1:block:1"]', 'SUCCEEDED', 'EDIT_CONFLICT', '["검증 문단"]', 0, ?)
                """, jobId, requesterId, eventId);
        this.applicationEventPublisher.publishEvent(new GenerationJobChanged(requesterId));
        return ResponseVo.buildResponse(Map.of("job_id", jobId, "event_id", eventId,
                "status", "SUCCEEDED", "application_status", "EDIT_CONFLICT"));
    }
}
