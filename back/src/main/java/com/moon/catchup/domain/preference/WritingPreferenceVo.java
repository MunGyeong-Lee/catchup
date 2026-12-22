package com.moon.catchup.domain.preference;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.template.TemplateDocumentType;
import lombok.Getter;

/** 현재 계정에서 사용할 수 있는 기본 작성 설정을 전달한다. */
@Getter
public class WritingPreferenceVo {
    private final UUID revision;
    private final Map<String, Object> personal;
    private final Map<TemplateDocumentType, Long> templates;

    /** 검증한 설정을 초기화한다.
     * @param revision 조회 버전
     * @param personal 작성 지침
     * @param templates 유형별 템플릿
     */
    private WritingPreferenceVo(UUID revision, Map<String, Object> personal, Map<TemplateDocumentType, Long> templates) {
        this.revision = revision;
        this.personal = Map.copyOf(personal);
        this.templates = Map.copyOf(templates);
    }

    /** 사용 가능한 설정만 사본으로 만든다.
     * @param revision 조회 버전
     * @param personal 작성 지침
     * @param templates 유형별 템플릿
     * @return 개인 설정
     */
    public static WritingPreferenceVo of(UUID revision, Map<String, Object> personal, Map<TemplateDocumentType, Long> templates) {
        return new WritingPreferenceVo(revision, personal, templates);
    }
}
