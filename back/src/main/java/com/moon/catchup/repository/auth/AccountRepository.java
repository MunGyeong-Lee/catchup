package com.moon.catchup.repository.auth;

import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.auth.AccountEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;

/** 정규화한 로그인 이메일로 사용자를 조회하고 등록한다. */
public interface AccountRepository extends JpaRepository<AccountEntity, UUID> {
    /**
     * 이메일이 겹치는 동시 요청도 PostgreSQL 유일 제약으로 판정한다.
     * 중복 예외의 상세 정보에 계정 정보가 포함되지 않도록 충돌한 행은 생략한다.
     * @param id 계정 식별자
     * @param email 정규화된 이메일
     * @param passwordHash 단방향 해시 또는 소셜 전용 계정의 null
     * @param name 표시 이름 또는 null
     * @return 등록 1건 또는 중복 0건
     */
    @Modifying
    @NativeQuery("""
            INSERT INTO catchup_users(user_id, email, password_hash, name) VALUES (:id, :email, :passwordHash, :name)
            ON CONFLICT (email) DO NOTHING
            """)
    public int create(UUID id, String email, String passwordHash, String name);

    /**
     * 로그인할 이메일을 조회한다.
     * @param email 정규화한 이메일
     * @return 일치하는 계정
     */
    public Optional<AccountEntity> findByEmail(String email);

    /**
     * 한 계정에서 여러 제공자를 동시에 연결하거나 해제할 때 로그인 수단 검사를 직렬화한다.
     * @param userId 로그인 계정 식별자
     * @return 변경을 위해 잠근 계정
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    public Optional<AccountEntity> findForUpdateByUserId(UUID userId);
}
