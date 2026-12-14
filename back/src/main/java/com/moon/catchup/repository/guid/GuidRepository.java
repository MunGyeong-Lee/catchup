package com.moon.catchup.repository.guid;

import java.time.Instant;

import com.moon.catchup.domain.guid.GuidEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** 가이드의 저장, 식별자 조회와 삭제를 제공한다. */
public interface GuidRepository extends JpaRepository<GuidEntity, Long> {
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
     * 식별자에 해당하는 가이드를 한 DELETE 문으로 삭제한다.
     *
     * <p>기본 삭제 메서드는 영향받은 행 수를 반환하지 않는다. JPQL 삭제는 엔티티를 미리
     * 조회하지 않고 삭제 건수로 동시 요청이 이미 대상을 삭제했는지 판단할 수 있다.
     * 호출 흐름은 삭제할 엔티티를 영속성 컨텍스트에 미리 로드하지 않는다.
     *
     * @param guidId 삭제할 가이드 식별자
     * @return 삭제한 행 수. 대상이 없으면 0
     */
    @Modifying
    @Query("DELETE FROM GuidEntity guid WHERE guid.guidId = :guidId")
    public int deleteGuide(long guidId);
}
