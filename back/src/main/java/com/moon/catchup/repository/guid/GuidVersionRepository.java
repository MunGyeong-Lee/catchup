package com.moon.catchup.repository.guid;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.guid.GuidVersionEntity;
import com.moon.catchup.domain.guid.GuidVersionSummaryVo;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;

/** 가이드별 불변 이력을 조회하고 과거에 저장된 PNG 참조를 추적한다. */
public interface GuidVersionRepository extends JpaRepository<GuidVersionEntity, Long> {
    /**
     * 원본 이미지가 포함된 대용량 JSONB를 제외하고 최신 버전부터 조회한다.
     * @param guidId 가이드 식별자
     * @param pageable 조회할 페이지
     * @return 버전 요약 페이지
     */
    @Query("""
            SELECT new com.moon.catchup.domain.guid.GuidVersionSummaryVo(
                v.versionId, v.title, v.createdAt, v.reason, v.restoredFrom)
            FROM GuidVersionEntity v WHERE v.guidId = :guidId ORDER BY v.versionId DESC
            """)
    public Page<GuidVersionSummaryVo> getVersions(long guidId, Pageable pageable);

    /**
     * 버전 관리 적용 전 문서에 초기 이력이 필요한지 확인한다.
     * @param guidId 가이드 식별자
     * @return 이력 존재 여부
     */
    public boolean existsByGuidId(long guidId);

    /**
     * 페이지 오프셋 범위를 벗어났을 때 전체 건수를 조회한다.
     * @param guidId 가이드 식별자
     * @return 버전 수
     */
    public long countByGuidId(long guidId);

    /**
     * 지정한 가이드가 소유한 버전만 조회한다.
     * @param guidId 가이드 식별자
     * @param versionId 버전 식별자
     * @return 버전 또는 빈 값
     */
    public Optional<GuidVersionEntity> findByGuidIdAndVersionId(long guidId, long versionId);

    /**
     * PNG 읽기 시 PostgreSQL JSONB 포함 검사로 해당 사본의 크기 정보를 가진 이력 한 건만 읽는다.
     * @param guidId 가이드 식별자
     * @param imageId PNG 식별자
     * @return 해당 PNG를 포함한 버전 또는 빈 값
     */
    @NativeQuery("""
            SELECT * FROM guid_versions WHERE guid_id = :guidId
              AND (content -> 'images') @> jsonb_build_array(jsonb_build_object('imageId', CAST(:imageId AS text)))
            ORDER BY version_id DESC LIMIT 1
            """)
    public Optional<GuidVersionEntity> findImageVersion(long guidId, UUID imageId);

    /**
     * 가이드 삭제와 정리 시 모든 이력의 JSONB를 전송하지 않고 PostgreSQL에서 PNG 식별자만 추출한다.
     * @param guidId 가이드 식별자
     * @return 중복을 제외한 사본 식별자 목록
     */
    @NativeQuery("""
            SELECT DISTINCT CAST(image ->> 'imageId' AS uuid)
            FROM guid_versions v CROSS JOIN LATERAL jsonb_array_elements(v.content -> 'images') image
            WHERE v.guid_id = :guidId
            """)
    public List<UUID> getImageIds(long guidId);
}
