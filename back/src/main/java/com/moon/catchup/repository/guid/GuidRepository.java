package com.moon.catchup.repository.guid;

import com.moon.catchup.domain.guid.GuidEntity;
import org.springframework.data.jpa.repository.JpaRepository;

/** 가이드의 저장과 식별자 조회를 제공한다. */
public interface GuidRepository extends JpaRepository<GuidEntity, Long> {
}
