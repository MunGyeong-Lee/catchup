package com.moon.catchup.common.security;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** 생성 워커의 실행 범위를 작업의 요청자로 제한한다. */
@Component
public class JobUserScope {
    /**
     * 저장된 작업의 요청자로 실행한다.
     * @param userId 작업 요청자
     * @param action 요청자를 확인한 작업
     */
    public void runAs(UUID userId, Runnable action) {
        CurrentUser.runAs(userId, action);
    }
}
