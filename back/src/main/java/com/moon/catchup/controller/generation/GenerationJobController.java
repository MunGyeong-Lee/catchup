package com.moon.catchup.controller.generation;

import java.util.UUID;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.ai.AiConnectionRequestGuard;
import com.moon.catchup.controller.generation.dto.GenerationJobRequest;
import com.moon.catchup.controller.generation.dto.GenerationJobResponse;
import com.moon.catchup.service.generation.GenerationJobService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 로컬 화면에서 요청한 가이드 생성 작업을 접수한다. */
@RestController
@RequiredArgsConstructor
public class GenerationJobController implements GenerationJobDocs {
    private final AiConnectionRequestGuard aiConnectionRequestGuard;
    private final GenerationJobService generationJobService;

    /** 가이드 생성 작업 접수. {@inheritDoc} */
    @Override
    @PostMapping(value = "/api/documents/{documentId}/generation-jobs", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ResponseVo create(@PathVariable long documentId, @Valid @RequestBody GenerationJobRequest req,
                             HttpServletRequest request, HttpServletResponse response) {
        this.aiConnectionRequestGuard.validateGeneration(request, response);
        UUID jobId = this.generationJobService.create(documentId, req);
        return ResponseVo.buildResponse(new GenerationJobResponse(jobId));
    }
}
