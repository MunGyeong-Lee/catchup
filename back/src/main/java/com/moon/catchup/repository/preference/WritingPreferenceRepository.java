package com.moon.catchup.repository.preference;

import java.util.UUID;

import com.moon.catchup.domain.preference.WritingPreferenceEntity;
import org.springframework.data.jpa.repository.JpaRepository;

/** 서버 인증 주체의 계정 ID를 기본 키로 설정 한 건을 저장한다. */
public interface WritingPreferenceRepository extends JpaRepository<WritingPreferenceEntity, UUID> {
}
