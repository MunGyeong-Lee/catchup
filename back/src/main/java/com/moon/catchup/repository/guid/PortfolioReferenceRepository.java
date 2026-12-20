package com.moon.catchup.repository.guid;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.guid.PortfolioReferenceEntity;
import com.moon.catchup.domain.guid.PortfolioReferenceVo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** 가이드 범위에서만 원본과 첨부 버전을 조회하고 관리한다. */
public interface PortfolioReferenceRepository extends JpaRepository<PortfolioReferenceEntity, UUID> {
    /**
     * 최대 100MiB의 원본 및 분석 이미지를 메모리에 올리지 않고 등록 순서대로 목록을 조회한다.
     * @param guidId 가이드 식별자
     * @return 메타데이터 목록
     */
    @Query("""
            SELECT new com.moon.catchup.domain.guid.PortfolioReferenceVo(
                r.referenceId, r.fileName, r.contentType, r.byteSize)
            FROM PortfolioReferenceEntity r WHERE r.guidId = :guidId ORDER BY r.createdAt, r.referenceId
            """)
    public List<PortfolioReferenceVo> getReferences(long guidId);

    /**
     * 생성 접수와 동시 수정 검사에 필요한 버전만 읽어 파일 로딩을 피한다.
     * @param guidId 가이드 식별자
     * @return 등록 순서의 첨부 식별자
     */
    @Query("SELECT r.referenceId FROM PortfolioReferenceEntity r WHERE r.guidId = :guidId ORDER BY r.createdAt, r.referenceId")
    public List<UUID> getReferenceIds(long guidId);

    /**
     * 원본을 제외한 분석 이미지 배열만 파일 등록 순서로 읽는다.
     * @param guidId 가이드 식별자
     * @return 첨부별 페이지 이미지 배열
     */
    @Query("SELECT r.analysisImages FROM PortfolioReferenceEntity r WHERE r.guidId = :guidId ORDER BY r.createdAt, r.referenceId")
    public List<String[]> getAnalysisImages(long guidId);

    /**
     * 가이드에 속한 원본 파일을 조회한다.
     * @param guidId 가이드 식별자
     * @param referenceId 첨부 식별자
     * @return 해당 첨부 또는 빈 값
     */
    public Optional<PortfolioReferenceEntity> findByGuidIdAndReferenceId(long guidId, UUID referenceId);

    /**
     * 원본을 읽지 않고 지정한 가이드에 속한 첨부 한 건을 삭제한다.
     * @param guidId 가이드 식별자
     * @param referenceId 첨부 식별자
     * @return 삭제한 행 수
     */
    @Modifying
    @Query("DELETE FROM PortfolioReferenceEntity r WHERE r.guidId = :guidId AND r.referenceId = :referenceId")
    public int deleteReference(long guidId, UUID referenceId);
}
