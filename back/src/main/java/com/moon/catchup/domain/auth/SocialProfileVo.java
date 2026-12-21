package com.moon.catchup.domain.auth;

import lombok.Getter;

/** 제공자가 확인한 고유 식별자와 선택적으로 공개한 연락처를 담는다. */
@Getter
public final class SocialProfileVo {
    private final String subject;
    private final String email;

    /** 검증된 프로필을 초기화한다. */
    private SocialProfileVo(String subject, String email) {
        this.subject = subject;
        this.email = email;
    }

    /**
     * 제공자의 고유 식별자를 보존하고 비어 있는 이메일은 생략한다.
     * @param subject 제공자 내에서 고유한 사용자 식별자
     * @param email 계정 자동 연동 근거로 사용할 수 없는 선택 정보
     * @return 토큰을 포함하지 않은 프로필
     * @throws IllegalArgumentException 식별자가 없는 경우
     */
    public static SocialProfileVo of(String subject, String email) {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Missing provider subject");
        }
        return new SocialProfileVo(subject, email == null || email.isBlank() ? null : email.strip());
    }
}
