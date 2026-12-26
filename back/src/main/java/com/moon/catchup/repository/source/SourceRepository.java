package com.moon.catchup.repository.source;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.moon.catchup.domain.source.SourceDetailsVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.OwnedRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 소스의 저장, 조회, 행 잠금과 목록 표시 정보 조회를 담당한다. */
public interface SourceRepository extends OwnedRepository<SourceEntity> {
    /**
     * 지정한 소스 유형으로 필터링한 후 페이지의 정렬과 범위를 적용한다.
     *
     * @param sourceType 조회할 소스 유형
     * @param pageable 적용할 페이지와 정렬 조건
     * @return 해당 유형의 페이지와 전체 건수
     */
    @Query("SELECT item FROM SourceEntity item WHERE item.type = :sourceType AND " + OWNER_CONDITION)
    public Page<SourceEntity> findByType(SourceType sourceType, Pageable pageable);

    /**
     * 여러 범위에서 선택된 소스를 한 번에 소유자 범위로 조회한다.
     * @param ids 중복을 제거한 비어 있지 않은 소스 식별자 집합
     * @return 요청자 소유의 소스 목록
     */
    @Query("SELECT item FROM SourceEntity item WHERE item.id IN :ids AND " + OWNER_CONDITION)
    public List<SourceEntity> findOwnedSources(@Param("ids") Set<Long> ids);

    /**
     * 지정한 유형에 해당하는 소스의 전체 건수를 조회한다.
     *
     * @param sourceType 집계할 소스 유형
     * @return 해당 유형의 소스 건수
     */
    @Query("SELECT count(item) FROM SourceEntity item WHERE item.type = :sourceType AND " + OWNER_CONDITION)
    public long countByType(SourceType sourceType);

    /**
     * 검증된 소스를 저장하고 DB에서 발급한 식별자를 돌려준다.
     *
     * @param details 유형별 상세 입력
     * @return 소스 엔티티
     */
    public default SourceEntity insert(SourceDetailsVo details) {
        return save(details.convertToSourceEntity());
    }

    /**
     * 쓰기 작업에서는 소스 행을 잠그고 읽기 작업에서는 잠금 없이 조회한다.
     *
     * @param id 소스 식별자
     * @param lock 쓰기 잠금을 획득할지 여부
     * @return 조회한 소스 엔티티 또는 일치하는 행이 없으면 빈 값
     */
    public default Optional<SourceEntity> find(long id, boolean lock) {
        return lock ? findForUpdate(id) : findById(id);
    }

    /**
     * 현재 트랜잭션에 소스 행의 쓰기 잠금을 획득한다.
     *
     * <p>PostgreSQL의 {@code FOR UPDATE}로 같은 소스의 수정과 삭제를 직렬화한다.
     * 호출자는 쓰기 트랜잭션이 끝날 때까지 잠금을 유지한다.
     *
     * @param id 소스 식별자
     * @return 조회한 소스 엔티티 또는 일치하는 행이 없으면 빈 값
     */
    @NativeQuery("SELECT * FROM sources WHERE source_id = :id "
            + "AND owner_id IS NOT DISTINCT FROM " + CURRENT_OWNER + " FOR UPDATE")
    public Optional<SourceEntity> findForUpdate(@Param("id") long id);

    /**
     * 잠근 소스가 현재 사용자의 문서에 연결되어 있는지 확인한다.
     * <p>문서 엔티티에 의존하지 않고 #248의 document_sources 복합 외래 키를 참조하는 행만 조회한다.
     * PostgreSQL에서 원본의 FOR UPDATE 잠금은 새 연결의 외래 키 검사와 충돌하므로
     * 유형 변경 트랜잭션이 끝날 때까지 새 연결이 확정되지 않는다.
     *
     * @param id 현재 트랜잭션에서 잠근 소스 식별자
     * @return 연결이 하나라도 있으면 true
     */
    @NativeQuery("SELECT EXISTS (SELECT 1 FROM document_sources WHERE source_id = :id AND owner_id = "
            + CURRENT_OWNER + ")")
    public boolean existsDocumentLink(@Param("id") long id);

    /**
     * 잠긴 소스의 필드가 실제로 달라졌을 때만 같은 트랜잭션에서 저장한다.
     *
     * @param id 현재 트랜잭션이 잠근 소스 식별자
     * @param details 유형별 상세 입력
     * @return 소스 필드가 바뀌었으면 true
     */
    public default boolean update(long id, SourceDetailsVo details) {
        Optional<SourceEntity> source = findById(id);
        if (source.isEmpty() || !source.get().updateDetails(details)) {
            return false;
        }
        flush();
        return true;
    }

    /**
     * 이미 잠근 소스의 수정 시각을 실제 변경이 일어난 트랜잭션에서 기록한다.
     *
     * <p>잠금을 기다린 시간을 반영하기 위해 DB 트랜잭션 시작 시각 대신
     * PostgreSQL의 현재 시각을 사용한다.
     *
     * @param id 현재 트랜잭션이 잠근 소스 식별자
     */
    @Modifying
    @NativeQuery("UPDATE sources SET updated_at = clock_timestamp() WHERE source_id = :id "
            + "AND owner_id IS NOT DISTINCT FROM " + CURRENT_OWNER)
    public void updateTimestamp(@Param("id") long id);

    /**
     * 첨부 및 완료 요청과 연결을 정리한 소스 행을 삭제한다.
     *
     * @param id 소스 식별자
     */
    @Modifying
    @NativeQuery("DELETE FROM sources WHERE source_id = :id "
            + "AND owner_id IS NOT DISTINCT FROM " + CURRENT_OWNER)
    public void delete(@Param("id") long id);

    /**
     * 현재 사용자에게 남아 있는 같은 입력 중 마지막으로 요청한 AI 결과를 재사용한다.
     * @param key 원본 바이트, 본문, 범위 및 규격의 해시
     * @return 편집본과 분리된 캐시를 가진 소스
     */
    @Query("SELECT item FROM SourceEntity item WHERE item.analysisKey = :key AND " + OWNER_CONDITION
            + " ORDER BY item.analysisRequestedAt DESC, item.id DESC LIMIT 1")
    public Optional<SourceEntity> getCachedAnalysis(String key);

    /**
     * 잠근 소스의 수정 후 시각을 DB 정밀도로 조회한다.
     * @param id 현재 소유자의 소스
     * @return 원본 저장 후 다음 보완의 기준 시각
     */
    @Query("SELECT item.updatedAt FROM SourceEntity item WHERE item.id = :id AND " + OWNER_CONDITION)
    public Instant getStoredUpdatedAt(@Param("id") long id);
}
