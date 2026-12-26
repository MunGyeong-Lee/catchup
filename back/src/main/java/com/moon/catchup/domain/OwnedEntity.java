package com.moon.catchup.domain;

import java.util.UUID;

import com.moon.catchup.common.security.CurrentUser;
import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/**
 * 소스·템플릿·문서와 연결 자료의 최초 저장 시 인증된 소유자를 고정한다.
 *
 * <p>소유자는 요청에서 받지 않는다. 기존 설치의 미이관 자료는 별도의 관리자 이관에서만 할당한다.
 */
@Getter
@MappedSuperclass
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class OwnedEntity extends BaseEntity {
    @Column(name = "owner_id", updatable = false)
    private UUID ownerId;

    /** 새 자료의 소유자를 등록 트랜잭션에서 확인한다. */
    @PrePersist
    private void assignOwner() {
        this.ownerId = CurrentUser.id();
    }
}
