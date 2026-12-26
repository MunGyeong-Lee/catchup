package com.moon.catchup.repository.auth;

import java.util.UUID;

import com.moon.catchup.domain.auth.AccountEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;

/**
 * 사용자 자료의 식별자를 유지하고 PostgreSQL에서 소유자만 변경한다.
 * <p>전체 본문과 첨부를 읽지 않고 한 스냅샷에서 신구 자료의 수를 집계한다.
 * 가이드 버전과 이미지, 소스 첨부는 기존 부모의 소유권을 따른다.
 */
public interface AccountMergeRepository extends Repository<AccountEntity, UUID> {
    /** @return 이전할 자료의 종류별 건수 */
    @NativeQuery("""
            SELECT (SELECT count(*) FROM sources WHERE owner_id = :owner) AS sources,
                   (SELECT count(*) FROM templates WHERE owner_id = :owner)
                       + (SELECT count(*) FROM templates_v2 WHERE owner_id = :owner) AS templates,
                   (SELECT count(*) FROM guids WHERE owner_id = :owner)
                       + (SELECT count(*) FROM documents WHERE owner_id = :owner) AS guides,
                   (SELECT count(*) FROM generation_jobs WHERE requester_id = :owner) AS jobs
            """)
    public Counts countResources(UUID owner);

    /** 소유자별 자료 수만 읽는 집계 결과 */
    public interface Counts {
        public long getSources();
        public long getTemplates();
        public long getGuides();
        public long getJobs();
    }

    /**
     * 문서와 소스, 템플릿 및 이미지의 식별자와 저장 경로를 유지하고 소유자만 이전한다.
     * <p>PostgreSQL의 데이터 변경 CTE를 사용해 복합 외래 키의 양쪽을 한 문장에서 갱신한다.
     * 연결 행과 자산은 건수에서 제외하고 실제 변경한 상위 자료만 집계한다.
     * @param source 통합할 계정
     * @param target 유지할 계정
     * @return 미리보기와 대조할 이전 건수
     */
    @NativeQuery("""
            WITH moved_sources AS (
                UPDATE sources SET owner_id = :target WHERE owner_id = :source RETURNING 1
            ), moved_templates AS (
                UPDATE templates_v2 SET owner_id = :target WHERE owner_id = :source RETURNING 1
            ), moved_documents AS (
                UPDATE documents SET owner_id = :target WHERE owner_id = :source RETURNING 1
            ), moved_links AS (
                UPDATE document_sources SET owner_id = :target WHERE owner_id = :source
            ), moved_assets AS (
                UPDATE document_assets SET owner_id = :target WHERE owner_id = :source
            ), moved_legacy_templates AS (
                UPDATE templates SET owner_id = :target WHERE owner_id = :source RETURNING 1
            ), moved_guids AS (
                UPDATE guids SET owner_id = :target WHERE owner_id = :source RETURNING 1
            ), moved_jobs AS (
                UPDATE generation_jobs SET requester_id = :target, event_id = 0
                WHERE requester_id = :source AND status IN ('FAILED', 'SUCCEEDED') RETURNING 1
            )
            SELECT (SELECT count(*) FROM moved_sources) AS sources,
                   (SELECT count(*) FROM moved_templates) + (SELECT count(*) FROM moved_legacy_templates) AS templates,
                   (SELECT count(*) FROM moved_documents) + (SELECT count(*) FROM moved_guids) AS guides,
                   (SELECT count(*) FROM moved_jobs) AS jobs
            """)
    public Counts moveResources(UUID source, UUID target);

    /** 완료된 업로드 재시도 기록을 함께 이전한다. */
    @Modifying
    @NativeQuery("UPDATE upload_attempts SET owner_id = :target WHERE owner_id = :source")
    public void moveUploads(UUID source, UUID target);

    /** 인증했던 단일 연동만 이전한다. */
    @Modifying
    @NativeQuery("""
            UPDATE catchup_social_accounts SET user_id = :target
            WHERE user_id = :source AND social_account_id = :link
            """)
    public int moveLink(UUID source, UUID target, UUID link);

    /** 유지된 계정에 제공자와 통합 시각만 남긴다. */
    @Modifying
    @NativeQuery("INSERT INTO account_merge_history(user_id, provider) VALUES (:target, :provider)")
    public void recordMerge(UUID target, String provider);

    /** 이전한 문서의 파일은 유지하고 원래 계정의 AI 자격 증명만 정리한다. */
    @Modifying
    @NativeQuery("INSERT INTO withdrawal_cleanup(user_id, target) VALUES (:source, 'ai')")
    public void enqueueCredentials(UUID source);
}
