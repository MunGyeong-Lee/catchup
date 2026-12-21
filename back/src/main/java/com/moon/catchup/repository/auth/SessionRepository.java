package com.moon.catchup.repository.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.auth.SessionEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** JWT 원문을 저장하지 않고 로그인 세션의 유효성을 조회한다. */
public interface SessionRepository extends JpaRepository<SessionEntity, UUID> {
    /**
     * 세션 주체와 만료 시각을 함께 확인한다.
     * @param sessionId JWT 식별자
     * @param userId 토큰 소유자
     * @param now 만료 판단 시각
     * @return 만료되지 않은 세션
     */
    public Optional<SessionEntity> findBySessionIdAndUserIdAndExpiresAtAfter(UUID sessionId, UUID userId, Instant now);

    /**
     * 재로그인할 때 만료된 세션을 정리한다.
     * @param now 만료 기준 시각
     */
    @Modifying
    @Query("DELETE FROM SessionEntity s WHERE s.expiresAt <= :now")
    public void deleteExpired(Instant now);

    /**
     * 외부 인증 중 로그아웃됐는지 다시 확인하고 연결 변경을 마칠 때까지 세션 삭제를 막는다.
     * @param sessionId 인증 시작 시의 세션
     * @param userId 요청자
     * @param now 만료 기준 시각
     * @return 잠근 유효 세션
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    public Optional<SessionEntity> findForShareBySessionIdAndUserIdAndExpiresAtAfter(
            UUID sessionId, UUID userId, Instant now);
}
