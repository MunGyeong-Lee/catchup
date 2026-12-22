package com.moon.catchup.controller.preference;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.preference.dto.WritingPreferenceRequest;
import com.moon.catchup.controller.preference.dto.WritingPreferenceResponse;
import com.moon.catchup.service.preference.WritingPreferenceService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 로그인 계정의 기본 작성 설정 요청을 처리한다. */
@RestController
@RequiredArgsConstructor
public class WritingPreferenceController implements WritingPreferenceDocs {
    private final WritingPreferenceService writingPreferenceService;

    /** 개인 작성 설정 조회 {@inheritDoc} */
    @Override
    @GetMapping("/api/writing-preferences")
    public ResponseVo get() {
        return ResponseVo.buildResponse(WritingPreferenceResponse.from(this.writingPreferenceService.get(null)));
    }

    /** 개인 작성 설정 교체 {@inheritDoc} */
    @Override
    @PutMapping("/api/writing-preferences")
    public ResponseVo update(@Valid @RequestBody WritingPreferenceRequest req) {
        return ResponseVo.buildResponse(WritingPreferenceResponse.from(this.writingPreferenceService.update(req)));
    }
}
