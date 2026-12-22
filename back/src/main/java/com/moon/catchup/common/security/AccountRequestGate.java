package com.moon.catchup.common.security;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** 로컬 서버에서 계정 삭제·통합과 해당 계정의 다른 HTTP 요청이 겹치지 않도록 한다. */
@Component
public final class AccountRequestGate {
    private final Map<UUID, Integer> readers = new HashMap<>();
    private volatile long revision;

    /** @return 인증 도중 계정이 제거됐는지 확인할 변경 순번 */
    public long getRevision() {
        return this.revision;
    }

    /**
     * 다른 요청을 기다리지 않고 계정 사용을 시작한다. -1은 단독 사용을 의미한다.
     * @param owner 사용할 계정
     * @param exclusive 계정 제거 작업 여부
     * @return 진입 성공 여부
     */
    public synchronized boolean enter(UUID owner, boolean exclusive) {
        int count = this.readers.getOrDefault(owner, 0);
        if (count < 0 || (exclusive && count > 0)) return false;
        this.readers.put(owner, exclusive ? -1 : count + 1);
        return true;
    }

    /** @param owner 요청을 완료한 계정 */
    public synchronized void leave(UUID owner) {
        int count = this.readers.get(owner);
        if (count < 0) this.revision++;
        if (count <= 1) this.readers.remove(owner);
        else this.readers.put(owner, count - 1);
    }
}
