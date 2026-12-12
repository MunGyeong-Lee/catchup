package com.moon.catchup.domain.guid;

import java.util.Objects;

import lombok.Getter;

/** 검증한 가이드 제목과 작성 설정을 담는다. */
@Getter
public final class GuidUpdateVo {
    private final String title;
    private final GuidContentVo content;

    /**
     * 검증한 수정 값을 초기화한다.
     *
     * @param title 앞뒤 공백을 제거한 가이드 제목
     * @param content 저장된 템플릿 복사본을 기준으로 검증하고 조립한 콘텐츠
     */
    private GuidUpdateVo(String title, GuidContentVo content) {
        this.title = title;
        this.content = content;
    }

    /**
     * 제목의 앞뒤 공백을 제거하고 검증한 콘텐츠와 결합한다.
     *
     * @param title 가이드 제목
     * @param content 저장된 템플릿 복사본을 기준으로 검증하고 조립한 콘텐츠
     * @return 가이드 수정 값
     * @throws NullPointerException 제목 또는 콘텐츠가 null인 경우
     * @throws IllegalArgumentException 제목이 비어 있거나 공백만 있는 경우
     */
    public static GuidUpdateVo of(String title, GuidContentVo content) {
        String normalizedTitle = Objects.requireNonNull(title, "title").strip();
        if (normalizedTitle.isEmpty()) {
            throw new IllegalArgumentException("Title must not be blank");
        }
        return new GuidUpdateVo(normalizedTitle, Objects.requireNonNull(content, "content"));
    }
}
