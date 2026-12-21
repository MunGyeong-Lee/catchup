package com.moon.catchup.repository.auth;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.auth.SocialAccountEntity;
import com.moon.catchup.domain.auth.SocialProvider;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;

/** 제공자 고유 식별자와 로그인 계정별 연결을 조회하고 등록한다. */
public interface SocialAccountRepository extends JpaRepository<SocialAccountEntity, UUID> {
    /**
     * 제공자별 고유 식별자로 로그인할 계정을 찾는다.
     * @param provider 제공자
     * @param subject 서버에서 확인한 제공자 식별자
     * @return 기존 연결
     */
    public Optional<SocialAccountEntity> findByProviderAndSubject(SocialProvider provider, String subject);

    /**
     * 계정당 최대 세 개의 소셜 로그인 수단을 조회한다.
     * @param userId 계정 식별자
     * @return 연결된 로그인 수단 목록
     */
    public List<SocialAccountEntity> findAllByUserId(UUID userId);

    /**
     * 서로 다른 계정에 대한 동시 연결도 PostgreSQL 유일 제약으로 판정한다.
     * <p>충돌한 소셜 계정 식별자가 SQL 오류에 포함되지 않도록 충돌 행은 생략한다.
     * @param id 연결 식별자
     * @param userId Catchup 계정 식별자
     * @param provider 제공자 코드
     * @param subject 제공자의 계정 식별자
     * @return 등록 1건 또는 중복 0건
     */
    @Modifying
    @NativeQuery("""
            INSERT INTO catchup_social_accounts(social_account_id, user_id, provider, subject)
            VALUES (:id, :userId, :provider, :subject) ON CONFLICT DO NOTHING
            """)
    public int create(UUID id, UUID userId, String provider, String subject);
}
