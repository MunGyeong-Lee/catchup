package com.moon.catchup.domain.auth;

import java.util.UUID;

/**
 * 로그아웃으로 폐기한 세션의 스트림 종료를 요청한다.
 * @param sessionId 폐기된 세션 식별자
 */
public record SessionRevoked(UUID sessionId) {
}
