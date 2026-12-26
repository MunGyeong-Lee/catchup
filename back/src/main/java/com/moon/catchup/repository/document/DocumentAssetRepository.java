package com.moon.catchup.repository.document;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.document.DocumentAssetEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;

/** 소유권을 확인한 문서 안에서만 이미지 메타데이터를 찾는다. */
public interface DocumentAssetRepository extends JpaRepository<DocumentAssetEntity, UUID> {
    /** 현재 PostgreSQL 스키마에만 S3 업로드 보상 또는 삭제 의도를 기록한다.
     * @param key 재사용하지 않는 문서 이미지 상대 키
     * @param bucket 대상 버킷
     * @param prefix 대상 접두어
     */
    @Modifying
    @NativeQuery("""
            INSERT INTO document_image_cleanup (object_key, schema_name, bucket, key_prefix)
            VALUES (:key, current_schema(), :bucket, :prefix)
            """)
    public void enqueueCleanup(String key, String bucket, String prefix);

    /** PostgreSQL SKIP LOCKED로 업로드 중이거나 다른 정리기가 처리 중인 예약은 건너뛴다.
     * <p>모든 소유자의 문서 이미지와 첨부 원본, 줄바꿈으로 구분된 업로드 예약 키를 보호한다.
     * 기존 예약 형식에 맞춰 PostgreSQL 배열로 분리한 뒤 키 전체를 비교한다.
     * 삭제된 예약은 S3 작업과 같은 트랜잭션이 실패할 경우 복구된다.
     * @param key 문서 이미지 상대 키
     * @param bucket 현재 버킷
     * @param prefix 현재 접두어
     * @return 현재 환경의 미참조 예약을 확보한 경우 1
     */
    @Modifying
    @NativeQuery("""
            DELETE FROM document_image_cleanup WHERE object_key = (
                SELECT q.object_key FROM document_image_cleanup q
                WHERE q.object_key = :key AND q.schema_name = current_schema()
                  AND q.bucket = :bucket AND q.key_prefix = :prefix
                  AND NOT EXISTS (SELECT 1 FROM document_assets a WHERE a.object_key = q.object_key)
                  AND NOT EXISTS (SELECT 1 FROM attachments f WHERE f.object_key = q.object_key)
                  AND NOT EXISTS (
                      SELECT 1 FROM upload_attempts u
                      WHERE q.object_key = ANY(string_to_array(u.object_keys, chr(10)))
                  )
                FOR UPDATE OF q SKIP LOCKED
            )
            """)
    public int claimCleanup(String key, String bucket, String prefix);

    /** 현재 스키마와 S3 환경에 속하는 예약만 재시도한다.
     * @param bucket 현재 버킷
     * @param prefix 현재 접두어
     * @return 재확인할 키 목록
     */
    @NativeQuery("""
            SELECT object_key FROM document_image_cleanup
            WHERE schema_name = current_schema() AND bucket = :bucket AND key_prefix = :prefix
            """)
    public List<String> findCleanupKeys(String bucket, String prefix);

    /** @param documentId 소유 문서
     * @param id 이미지 식별자
     * @return 해당 문서의 이미지 또는 빈 값
     */
    public Optional<DocumentAssetEntity> findByDocumentIdAndId(Long documentId, UUID id);

    /** @param documentId 삭제할 소유 문서
     * @return 커밋 후 정리할 이미지 목록
     */
    public List<DocumentAssetEntity> findByDocumentId(Long documentId);
}
