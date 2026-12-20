package com.moon.catchup.service.guid;

import java.time.Instant;

import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidVersionEntity;
import com.moon.catchup.domain.guid.GuidVersionReason;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.GuidVersionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 문서와 이력을 같은 트랜잭션에 기록한다.
 *
 * <p>문서 변경을 먼저 flush해 낙관적 잠금 충돌을 확인하고 DB가 확정한 시각으로 이력을 만든다.
 * 이력 기능 적용 전 문서는 첫 실제 변경이 성공할 때 이전 상태도 먼저 기록한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class GuidVersionRecorder {
    private final GuidRepository guidRepository;
    private final GuidVersionRepository guidVersionRepository;

    /**
     * 최초 등록과 함께 첫 버전을 만든다.
     * @param guid DB 식별자가 있는 등록 직후의 가이드
     */
    public void createInitial(GuidEntity guid) {
        this.guidVersionRepository.save(new GuidVersionEntity(guid, GuidVersionReason.INITIAL, null,
                this.guidRepository.getStoredUpdatedAt(guid.getGuidId())));
    }

    /**
     * 직접 저장한 변경을 기록한다.
     * @param guid 변경할 가이드
     * @param edit 문서 편집 작업
     * @return DB에 저장된 최종 수정 시각
     */
    public Instant edit(GuidEntity guid, Runnable edit) {
        return this.record(guid, GuidVersionReason.MANUAL, null, edit);
    }

    /**
     * 모든 변경을 적용한 뒤 제목이나 콘텐츠가 실제로 달라졌을 때만 버전을 추가한다.
     * @param guid 변경할 가이드
     * @param reason 변경 사유
     * @param restoredFrom 복원할 버전 식별자. 그 외에는 null
     * @param edit 같은 가이드에 대한 전체 편집 작업
     * @return DB에 저장된 최종 수정 시각
     */
    public Instant record(GuidEntity guid, GuidVersionReason reason, Long restoredFrom, Runnable edit) {
        GuidVersionEntity before = new GuidVersionEntity(guid, GuidVersionReason.INITIAL, null, guid.getUpdatedAt());
        edit.run();
        if (before.matches(guid)) {
            return guid.getUpdatedAt();
        }
        this.guidRepository.flush();
        Instant updatedAt = this.guidRepository.getStoredUpdatedAt(guid.getGuidId());
        if (!this.guidVersionRepository.existsByGuidId(guid.getGuidId())) {
            this.guidVersionRepository.save(before);
        }
        this.guidVersionRepository.save(new GuidVersionEntity(guid, reason, restoredFrom, updatedAt));
        return updatedAt;
    }
}
