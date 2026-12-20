package com.moon.catchup.controller.generation;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.generation.dto.GenerationJobSummaryResponse;
import com.moon.catchup.service.generation.GenerationJobQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 현재 로그인 사용자의 AI 생성 작업 목록과 변경 알림을 제공한다. */
@RestController
@RequestMapping("/api/generation-jobs")
@RequiredArgsConstructor
public class GenerationJobFeedController implements GenerationJobFeedDocs {
    private final GenerationJobQueryService generationJobQueryService;
    private final GenerationJobEventStream generationJobEventStream;

    /** AI 생성 작업 목록 조회. {@inheritDoc} */
    @Override
    @GetMapping
    public ResponseVo list(@RequestParam(name = "page_number", defaultValue = "1") int pageNumber,
                           @RequestParam(name = "page_size", defaultValue = "20") int pageSize) {
        return ResponseVo.buildResponse(PageResponse.from(this.generationJobQueryService.getPage(pageNumber, pageSize)
                .map(GenerationJobSummaryResponse::from)));
    }

    /** AI 생성 작업 변경 알림 구독. {@inheritDoc} */
    @Override
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@RequestParam(name = "after", required = false) Long after,
                             @RequestHeader(name = "Last-Event-ID", required = false) Long lastEventId) {
        if (after != null && after < 0 || lastEventId != null && lastEventId < 0) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        return this.generationJobEventStream.subscribe(lastEventId == null ? after : lastEventId);
    }
}
