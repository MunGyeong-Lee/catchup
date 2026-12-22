package com.moon.catchup.repository.guid;

import java.time.Instant;
import java.util.Optional;

import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.repository.OwnedRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** 가이드의 저장, 식별자 조회와 삭제를 제공한다. */
public interface GuidRepository extends OwnedRepository<GuidEntity> {
    /**
     * PNG를 모두 읽거나 정리 대상 판정을 마칠 때까지 수정과 삭제를 막는다.
     * PostgreSQL 공유 잠금에는 쓰기 가능한 트랜잭션이 필요하다.
     *
     * @param guidId 가이드 식별자
     * @return 잠근 가이드 또는 삭제된 경우 빈 값
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT item FROM GuidEntity item WHERE item.guidId = :guidId AND " + OWNER_CONDITION)
    public Optional<GuidEntity> findForShareByGuidId(long guidId);

    /**
     * 생성 결과의 기준 시각 비교부터 작업 완료까지 가이드 수정과 삭제를 직렬화한다.
     * 본문이 동일해 UPDATE가 생략될 때도 비교한 행을 커밋까지 보호한다.
     *
     * @param guidId 접수한 가이드 식별자
     * @return 잠금을 얻은 현재 가이드 또는 삭제됐다면 빈 값
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT item FROM GuidEntity item WHERE item.guidId = :guidId AND " + OWNER_CONDITION)
    public Optional<GuidEntity> findForUpdateByGuidId(long guidId);

    /**
     * 가이드의 DB 수정 시각을 조회한다.
     *
     * <p>쓰기 트랜잭션에서 변경을 flush한 뒤 호출한다. 엔티티의 갱신 전 콜백에서
     * 기록한 Java 시각 대신 PostgreSQL에 실제로 저장된 정밀도의 값을 읽는다.
     *
     * @param guidId 수정한 가이드 식별자
     * @return 저장된 수정 시각
     */
    @Query("SELECT guid.updatedAt FROM GuidEntity guid WHERE guid.guidId = :guidId")
    public Instant getStoredUpdatedAt(long guidId);

    /**
     * 가이드 삭제와 작업 접수의 경합을 피하도록 가이드 배타 잠금 후 모든 요청자의 활성 작업을 확인한다.
     * @param guidId 삭제할 가이드 식별자
     * @return 대기 또는 실행 중 작업이 하나라도 있는지 여부
     */
    @Query("""
            SELECT EXISTS (SELECT 1 FROM GenerationJobEntity job
                           WHERE job.guidId = :guidId AND job.status IN (QUEUED, RUNNING))
            """)
    public boolean hasActiveGeneration(long guidId);

    /**
     * 삭제 시 FK를 비우기 전에 가이드의 최종 제목만 작업에 보존한다.
     * <p>이력 전체의 입력과 초안을 읽지 않도록 한 번의 갱신으로 처리한다.
     * @param guidId 삭제할 가이드 식별자
     * @param title 잠근 가이드의 현재 제목
     */
    @Modifying
    @Query("UPDATE GenerationJobEntity job SET job.guidTitle = :title WHERE job.guidId = :guidId AND job.guidTitle <> :title")
    public void preserveGenerationTitle(long guidId, String title);

    /**
     * 아직 다른 트랜잭션에 보이지 않는 신규 문서의 PNG 업로드와 정리를 직렬화한다.
     * PostgreSQL 트랜잭션 잠금은 등록 커밋 또는 롤백 시 해제된다.
     * @param guidId 신규 또는 정리 대상 문서
     * @return 잠금 획득 여부
     */
    @Query(value = "SELECT true FROM pg_advisory_xact_lock(-CAST(:guidId AS bigint))", nativeQuery = true)
    public boolean lockImageNamespace(long guidId);

    /**
     * 야간 PNG 정리에서만 모든 소유자의 파일을 보호하기 위해 사용자 조건 없이 가이드를 잠근다.
     * @param guidId 파일 키에 포함된 가이드 식별자
     * @return 보존 여부를 판정할 가이드 또는 빈 값
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    public Optional<GuidEntity> findForImageCleanupByGuidId(long guidId);
}
