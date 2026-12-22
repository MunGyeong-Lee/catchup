package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.WritingPlanRequest;
import com.moon.catchup.controller.guid.dto.WritingPlanResponse;
import com.moon.catchup.service.guid.WritingPlanService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 문서 작성 계획의 조회, 제안 및 저장 요청을 처리한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/documents/{documentId}/writing-plan")
public class WritingPlanController implements WritingPlanDocs {
    private final WritingPlanService writingPlanService;

    /** 작성 계획 조회 */
    @Override
    @GetMapping
    public ResponseVo get(@PathVariable long documentId) {
        return ResponseVo.buildResponse(WritingPlanResponse.from(this.writingPlanService.get(documentId, false)));
    }

    /** 작성 계획 제안 */
    @Override
    @PostMapping
    public ResponseVo suggest(@PathVariable long documentId) {
        return ResponseVo.buildResponse(WritingPlanResponse.from(this.writingPlanService.get(documentId, true)));
    }

    /** 검토한 작성 계획 저장 */
    @Override
    @PutMapping
    public ResponseVo update(@PathVariable long documentId, @Valid @RequestBody WritingPlanRequest request) {
        this.writingPlanService.update(documentId, request);
        return ResponseVo.buildResponse();
    }
}
