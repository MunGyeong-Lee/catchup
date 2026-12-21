package com.moon.catchup.domain.auth;

import java.net.URI;
import java.util.Locale;

import lombok.Getter;

/** 제공자가 확인한 고유 식별자와 선택적으로 공개한 연락처를 담는다. */
@Getter
public final class SocialProfileVo {
    private final String subject;
    private final String email;

    private final String name;
    private final String profileImageUrl;

    /** 검증된 프로필을 초기화한다. */
    private SocialProfileVo(String subject, String email, String name, String profileImageUrl) {
        this.subject = subject;
        this.email = email;
        this.name = name;
        this.profileImageUrl = profileImageUrl;
    }

    /**
     * 제공자의 고유 식별자를 보존하고 비어 있는 이메일은 생략한다.
     * @param subject 제공자 내에서 고유한 사용자 식별자
     * @param email 계정 자동 연동 근거로 사용할 수 없는 선택 정보
     * @return 토큰을 포함하지 않은 프로필
     * @throws IllegalArgumentException 식별자가 없는 경우
     */
    public static SocialProfileVo of(String subject, String email) {
        return of(subject, email, null, null);
    }

    /**
     * 동의받은 프로필만 정규화한다. 잘못된 선택 정보는 로그인을 막지 않는다.
     * @param subject 제공자 고유 ID
     * @param email 제공자 이메일
     * @param name 이름 또는 닉네임
     * @param profileImageUrl 제공자 프로필 이미지 주소
     * @return 인증 정보가 없는 프로필
     * @throws IllegalArgumentException 고유 ID가 없을 때
     */
    public static SocialProfileVo of(String subject, String email, String name, String profileImageUrl) {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Missing provider subject");
        }
        String address = email == null || email.isBlank() || email.length() > 254
                ? null : email.strip().toLowerCase(Locale.ROOT);
        String displayName = name == null || name.isBlank() || name.length() > 50 ? null : name.strip();
        return new SocialProfileVo(subject, address, displayName, secureImage(profileImageUrl));
    }

    /** 제공자 CDN의 HTTPS 이미지 주소만 브라우저에 전달한다. */
    private static String secureImage(String url) {
        if (url == null || url.length() > 2048) return null;
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host == null || uri.getUserInfo() != null || uri.getPort() != -1) return null;
            if (!host.endsWith(".kakaocdn.net") && !host.endsWith(".kakaocdn.com")
                    && !host.endsWith(".googleusercontent.com") && !host.endsWith(".pstatic.net")
                    && !host.endsWith(".naver.net")) return null;
            if ("http".equals(uri.getScheme())) return "https" + url.substring(4);
            return "https".equals(uri.getScheme()) ? url : null;
        } catch (IllegalArgumentException invalidUrl) {
            return null;
        }
    }
}
