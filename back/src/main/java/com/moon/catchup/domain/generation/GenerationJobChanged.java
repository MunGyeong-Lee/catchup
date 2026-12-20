package com.moon.catchup.domain.generation;

import java.util.UUID;

/**
 * 생성 작업이 변경된 요청자의 구독을 커밋 후 갱신한다.
 * @param requesterId 변경된 작업의 소유자
 */
public record GenerationJobChanged(UUID requesterId) {
}
