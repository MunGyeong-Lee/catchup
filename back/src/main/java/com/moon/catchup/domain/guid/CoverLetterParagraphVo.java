package com.moon.catchup.domain.guid;

import java.util.Map;
import java.util.Objects;

import lombok.Getter;

/** 자기소개서 문단의 작성 가이드와 주의사항을 담는다. */
@Getter
public final class CoverLetterParagraphVo {
    private final int paragraphId;
    private final String guidelines;

    /**
     * 문단 식별자와 작성 지침을 초기화한다.
     *
     * @param paragraphId 템플릿 문단 식별자
     * @param guidelines 문단의 작성 가이드와 주의사항. 작성 중에는 빈 문자열 허용
     */
    private CoverLetterParagraphVo(int paragraphId, String guidelines) {
        this.paragraphId = paragraphId;
        this.guidelines = guidelines;
    }

    /**
     * 문단 식별자와 작성 지침을 담는 값 객체를 만든다.
     *
     * @param paragraphId 템플릿 문단 식별자
     * @param guidelines 문단의 작성 가이드와 주의사항. 작성 중에는 빈 문자열 허용
     * @return 초기화한 값 객체
     */
    public static CoverLetterParagraphVo of(int paragraphId, String guidelines) {
        return new CoverLetterParagraphVo(paragraphId,
                Objects.requireNonNull(guidelines, "guidelines"));
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private CoverLetterParagraphVo(Map<?, ?> fields) {
        this.paragraphId = (Integer) fields.get("paragraphId");
        this.guidelines = Objects.requireNonNull((String) fields.get("guidelines"), "guidelines");
    }

    /**
     * 저장 필드에서 문단 식별자와 작성 지침을 복원한다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static CoverLetterParagraphVo from(Map<?, ?> fields) {
        return new CoverLetterParagraphVo(fields);
    }

    /**
     * 문단 식별자와 작성 지침을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        return Map.of("paragraphId", this.paragraphId,
                "guidelines", this.guidelines);
    }
}
