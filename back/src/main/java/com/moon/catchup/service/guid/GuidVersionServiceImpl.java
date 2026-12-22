package com.moon.catchup.service.guid;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidImageVo;
import com.moon.catchup.domain.guid.GuidVersionEntity;
import com.moon.catchup.domain.guid.GuidVersionReason;
import com.moon.catchup.domain.guid.GuidVersionSummaryVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.GuidVersionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 잠근 현재 가이드에 과거 버전을 적용하고 성공한 변경을 새 버전으로 기록한다. */
@Service
@RequiredArgsConstructor
public class GuidVersionServiceImpl implements GuidVersionService {
    private final GuidRepository guidRepository;
    private final GuidVersionRepository guidVersionRepository;
    private final GuidVersionRecorder guidVersionRecorder;
    private final GuidImageStorage guidImageStorage;
    private final GuidService guidService;

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<GuidVersionSummaryVo> list(long guidId, int pageNumber, int pageSize) {
        if (pageNumber < 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("page_number", "페이지 번호는 1부터 시작합니다."));
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("page_size", "페이지 크기는 1~100이어야 합니다."));
        }
        if (!this.guidRepository.existsById(guidId)) {
            throw new ApiException(ErrorCode.GUID_NOT_FOUND);
        }
        PageRequest request = PageRequest.of(pageNumber - 1, pageSize);
        if (request.getOffset() > Integer.MAX_VALUE) {
            return new PageImpl<>(List.of(), request, this.guidVersionRepository.countByGuidId(guidId));
        }
        return this.guidVersionRepository.getVersions(guidId, request);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GuidVo get(long guidId, long versionId) {
        GuidEntity guid = this.guidRepository.findById(guidId).orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        GuidVersionEntity version = this.getVersion(guidId, versionId);
        return GuidVo.from(guid, version, version.getDocumentUpdatedAt());
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public GuidVo restore(long guidId, long versionId, Instant expectedUpdatedAt) {
        GuidEntity guid = this.guidRepository.findForUpdateByGuidId(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        if (!guid.getUpdatedAt().equals(expectedUpdatedAt)) {
            throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        }
        GuidVersionEntity version = this.getVersion(guidId, versionId);
        for (GuidImageVo image : GuidImageVo.restoreList(version.getContent())) {
            this.guidImageStorage.read(guidId, image);
        }
        Instant updatedAt = this.guidVersionRecorder.record(guid, GuidVersionReason.RESTORE, versionId,
                () -> guid.update(version.getTitle(), version.getContent()));
        if (Boolean.TRUE.equals(guid.getContent().get("documentCopy"))) {
            return this.guidService.get(guidId);
        }
        return GuidVo.from(guid, version, updatedAt);
    }

    /**
     * 다른 가이드의 버전과 삭제된 버전을 구별하지 않고 거절한다.
     * @param guidId 조회한 가이드 식별자
     * @param versionId 버전 식별자
     * @return 가이드 소유 버전
     * @throws ApiException 버전을 찾을 수 없는 경우
     */
    private GuidVersionEntity getVersion(long guidId, long versionId) {
        return this.guidVersionRepository.findByGuidIdAndVersionId(guidId, versionId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_VERSION_NOT_FOUND));
    }
}
