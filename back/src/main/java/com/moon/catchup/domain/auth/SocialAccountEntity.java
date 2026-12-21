package com.moon.catchup.domain.auth;

import java.util.UUID;

import com.moon.catchup.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/**
 * 제공자별 고유 식별자와 Catchup 계정의 연결을 저장한다.
 * <p>제공자 이메일은 변경되거나 제공되지 않을 수 있다. 인증 후에는 식별자만 남긴다.
 */
@Entity
@Table(name = "catchup_social_accounts")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SocialAccountEntity extends BaseEntity {
    @Id
    @Column(name = "social_account_id", nullable = false, updatable = false)
    private UUID socialAccountId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, updatable = false)
    private SocialProvider provider;

    @Column(name = "subject", nullable = false, updatable = false)
    private String subject;
}
