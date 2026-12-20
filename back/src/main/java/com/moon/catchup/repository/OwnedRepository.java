package com.moon.catchup.repository;

import java.util.Optional;

import com.moon.catchup.domain.OwnedEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.NoRepositoryBean;

/**
 * 개인 자료를 식별자 조회, 목록, 건수 계산 단계부터 현재 사용자로 한정한다.
 *
 * <p>인증 주체는 쿼리 호출마다 서버에서 읽는다. NULL을 포함한 동등 비교를 사용하므로
 * 레거시 호환 실행에서도 소유자가 지정된 사용자의 데이터는 보이지 않는다.
 */
@NoRepositoryBean
public interface OwnedRepository<T extends OwnedEntity> extends JpaRepository<T, Long> {
    /** JPA 쿼리와 PostgreSQL 전용 쿼리가 공유하는 서버 인증 주체 식별자 바인딩이다. */
    public static final String CURRENT_OWNER = ":#{T(com.moon.catchup.common.security.CurrentUser).id()}";
    /** item으로 선언한 개인 자료의 소유자 범위다. */
    public static final String OWNER_CONDITION = "item.ownerId IS NOT DISTINCT FROM " + CURRENT_OWNER;

    /**
     * 현재 사용자에게 속한 한 건만 조회한다.
     * @param id 식별자
     * @return 소유한 자료 또는 빈 값
     */
    @Override
    @Query("SELECT item FROM #{#entityName} item WHERE id(item) = :id AND " + OWNER_CONDITION)
    public Optional<T> findById(Long id);

    /**
     * 현재 사용자에게 속하는 자료인지 확인한다.
     * @param id 식별자
     * @return 소유자와 식별자가 모두 일치하는지 여부
     */
    @Override
    @Query("SELECT count(item) > 0 FROM #{#entityName} item WHERE id(item) = :id AND " + OWNER_CONDITION)
    public boolean existsById(Long id);

    /**
     * 소유자 조건을 먼저 적용한 후 정렬과 페이지 범위를 제한한다.
     * @param pageable 페이지 조건
     * @return 현재 사용자의 자료 목록
     */
    @Override
    @Query("SELECT item FROM #{#entityName} item WHERE " + OWNER_CONDITION)
    public Page<T> findAll(Pageable pageable);

    /**
     * 전체 건수도 동일한 소유자 조건으로 계산한다.
     * @return 현재 사용자의 자료 수
     */
    @Override
    @Query("SELECT count(item) FROM #{#entityName} item WHERE " + OWNER_CONDITION)
    public long count();
}
