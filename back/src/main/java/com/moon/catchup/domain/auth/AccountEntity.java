package com.moon.catchup.domain.auth;

import java.util.UUID;

import com.moon.catchup.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/** Catchup 계정을 저장하며 일반 로그인에만 이메일과 비밀번호 해시를 사용한다. */
@Entity
@Table(name = "catchup_users")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccountEntity extends BaseEntity {
    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "email", updatable = false)
    private String email;

    @Column(name = "password_hash", updatable = false)
    private String passwordHash;
}
