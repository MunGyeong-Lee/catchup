package com.moon.catchup.controller.preference.dto;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.preference.WritingPreferenceVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 현재 계정에서 사용할 수 있는 기본 작성 설정을 전달한다. */
@Getter
@Schema(description = "원문과 분석을 제외한 내 기본 설정")
public class WritingPreferenceResponse {
    @Schema(description = "동시 변경 검사용 버전")
    private final UUID revision;
    @Schema(description = "유효한 tone, design, rules, exclusions, references")
    private final Map<String, Object> personal;
    @Schema(description = "유형별 기본 템플릿 ID")
    private final Map<TemplateDocumentType, Long> templates;

    /** 검증한 설정을 초기화한다.
     * @param vo 현재 계정의 설정
     */
    private WritingPreferenceResponse(WritingPreferenceVo vo) {
        this.revision = vo.getRevision();
        this.personal = vo.getPersonal();
        this.templates = vo.getTemplates();
    }

    /** 사용 가능한 설정만 사본으로 만든다.
     * @param vo 현재 계정의 설정
     * @return 개인 설정
     */
    public static WritingPreferenceResponse from(WritingPreferenceVo vo) {
        return new WritingPreferenceResponse(vo);
    }
}
