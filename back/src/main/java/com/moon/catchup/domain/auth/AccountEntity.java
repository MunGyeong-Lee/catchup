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

/** Catchup 계정을 저장하며 일반 로그인에만 비밀번호 해시를 사용한다. */
@Entity
@Table(name = "catchup_users")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccountEntity extends BaseEntity {
    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "email")
    private String email;

    @Column(name = "password_hash", updatable = false)
    private String passwordHash;

    @Column(name = "name", length = 50)
    private String name;

    @Column(name = "profile_image_url")
    private String profileImageUrl;

    /**
     * 비어 있는 프로필만 채워 기존 회원의 이름과 로그인 이메일을 유지한다.
     * @param profile 소셜 인증으로 확인한 선택 정보
     * @param availableEmail 다른 회원이 사용하지 않는 이메일 또는 null
     */
    public void completeProfile(SocialProfileVo profile, String availableEmail) {
        if (this.email == null) this.email = availableEmail;
        if (this.name == null) this.name = profile.getName();
        if (this.profileImageUrl == null) this.profileImageUrl = profile.getProfileImageUrl();
    }
}
