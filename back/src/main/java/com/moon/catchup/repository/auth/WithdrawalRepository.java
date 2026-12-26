package com.moon.catchup.repository.auth;

import java.util.List;
import java.util.UUID;

import com.moon.catchup.domain.auth.AccountEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * PostgreSQL의 DB 시각, 충돌 처리와 배열 연산을 사용해 세션별 확인과 삭제 대상을 관리한다.
 * <p>계정 행을 잠근 트랜잭션에서 FK 순서대로 삭제한다. 외부 정리 항목은 커밋 후 개별 완료한다.
 */
public interface WithdrawalRepository extends Repository<AccountEntity, UUID> {
    /**
     * 유효 세션에 마지막 확인만 5분간 보관한다.
     * @param owner 탈퇴 계정
     * @param session 현재 세션
     * @param token 새 확인값
     * @param link 검증한 연동 식별자. 비밀번호 검증은 null
     * @return 저장한 행 수
     */
    @Modifying
    @NativeQuery("""
            INSERT INTO withdrawal_proofs(session_id, token, social_account_id, expires_at)
            SELECT session_id, :token, :link, clock_timestamp() + interval '5 minutes'
            FROM catchup_sessions WHERE session_id = :session AND user_id = :owner AND expires_at > clock_timestamp()
            ON CONFLICT (session_id) DO UPDATE SET token = excluded.token,
                social_account_id = excluded.social_account_id, expires_at = excluded.expires_at
            """)
    public int issue(UUID owner, UUID session, UUID token, UUID link);

    /**
     * 세션과 확인이 모두 유효할 때만 한 번 소비한다.
     * @param owner 탈퇴 계정
     * @param session 현재 세션
     * @param token 최종 요청의 확인값
     * @return 일치하면 1, 만료 또는 불일치하면 0
     */
    @Modifying
    @NativeQuery("""
            DELETE FROM withdrawal_proofs p USING catchup_sessions s
            WHERE p.session_id = s.session_id AND s.session_id = :session AND s.user_id = :owner
              AND p.token = :token AND least(p.expires_at, s.expires_at) > clock_timestamp()
            """)
    public int consume(UUID owner, UUID session, UUID token);

    /** 생성 중이거나 업로드 예약이 아직 정리되지 않은 계정을 찾는다. */
    @NativeQuery("""
            SELECT EXISTS (SELECT 1 FROM generation_jobs WHERE requester_id = :owner AND status IN ('QUEUED','RUNNING'))
                OR EXISTS (SELECT 1 FROM upload_attempts WHERE owner_id = :owner
                    AND completed_at IS NULL AND source_id IS NULL)
            """)
    public boolean busy(UUID owner);

    /** @return 스트림 종료를 알릴 세션 목록 */
    @NativeQuery("SELECT session_id FROM catchup_sessions WHERE user_id = :owner")
    public List<UUID> sessions(UUID owner);

    /** 첨부와 예약 키의 중복을 제거하고 가이드 현재본과 버전의 PNG 키와 AI 인증 정리를 예약한다. */
    @Modifying
    @NativeQuery("""
            INSERT INTO withdrawal_cleanup(user_id, target)
            SELECT :owner, 'ai'
            UNION SELECT :owner, 'guid-images/' || docs.guid_id || '/' || CAST(image ->> 'imageId' AS uuid) || '.png'
            FROM (
                SELECT guid_id, content FROM guids WHERE owner_id = :owner
                UNION ALL SELECT v.guid_id, v.content FROM guid_versions v JOIN guids g USING(guid_id)
                    WHERE g.owner_id = :owner
            ) docs CROSS JOIN LATERAL jsonb_array_elements(docs.content -> 'images') image
            UNION SELECT :owner, object_key FROM attachments JOIN sources USING(source_id) WHERE owner_id = :owner
            UNION SELECT :owner, unnest(string_to_array(object_keys, chr(10))) FROM upload_attempts WHERE owner_id = :owner
            """)
    public void enqueue(UUID owner);

    /** 다른 소유자 또는 이관 전 자료가 참조하는 키는 정리하지 않는다. */
    @NativeQuery("""
            SELECT EXISTS (SELECT 1 FROM document_assets WHERE object_key = :key)
                OR EXISTS (SELECT 1 FROM attachments WHERE object_key = :key)
                OR EXISTS (SELECT 1 FROM upload_attempts WHERE :key = ANY(string_to_array(object_keys, chr(10))))
            """)
    public boolean referenced(String key);

    /** @return 미완료 계정 목록 */
    @NativeQuery("SELECT DISTINCT user_id FROM withdrawal_cleanup")
    public List<UUID> pending();

    /** @return 해당 계정의 외부 정리 목록 */
    @NativeQuery("SELECT target FROM withdrawal_cleanup WHERE user_id = :owner ORDER BY target")
    public List<String> targets(UUID owner);

    /** 성공한 항목만 독립 커밋한다. */
    @Transactional
    @Modifying
    @NativeQuery("DELETE FROM withdrawal_cleanup WHERE user_id = :owner AND target = :target")
    public void finish(UUID owner, String target);

    /**
     * 본인의 generation_jobs 행을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM generation_jobs WHERE requester_id = :owner")
    public void deleteJobs(UUID owner);

    /**
     * 본인의 upload_attempts 행을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM upload_attempts WHERE owner_id = :owner")
    public void deleteAttempts(UUID owner);

    /**
     * 본인의 attachments 행을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM attachments WHERE source_id IN (SELECT source_id FROM sources WHERE owner_id = :owner)")
    public void deleteAttachments(UUID owner);

    /**
     * 탈퇴 계정의 문서 이미지 메타데이터를 삭제하면서 문서 ID와 자산 UUID가 일치하는 전용 키만 예약한다.
     * <p>PostgreSQL DELETE RETURNING으로 조회와 삭제 사이의 변경을 방지한다.
     * 공유 첨부와 업로드 예약이 참조하는 키는 보존한다. 예약 실패 시 계정 삭제와 함께 롤백한다.
     * @param owner 탈퇴 계정
     * @param bucket 현재 S3 버킷
     * @param prefix 현재 객체 키 접두어
     * @return 커밋 뒤 정리할 이미지 수
     */
    @Modifying
    @NativeQuery("""
            WITH removed AS (
                DELETE FROM document_assets WHERE owner_id = :owner RETURNING document_id, asset_id, object_key
            )
            INSERT INTO document_image_cleanup(object_key, schema_name, bucket, key_prefix)
            SELECT r.object_key, current_schema(), :bucket, :prefix FROM removed r
            WHERE r.object_key = 'document-images/' || r.document_id || '/' || r.asset_id
              AND NOT EXISTS (SELECT 1 FROM attachments a WHERE a.object_key = r.object_key)
              AND NOT EXISTS (SELECT 1 FROM upload_attempts u
                              WHERE r.object_key = ANY(string_to_array(u.object_keys, chr(10))))
            """)
    public int enqueueDocumentImages(UUID owner, String bucket, String prefix);

    /** 문서 및 종속 소스 연결을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM documents WHERE owner_id = :owner")
    public void deleteDocuments(UUID owner);

    /** 자유배치 템플릿을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM templates_v2 WHERE owner_id = :owner")
    public void deleteDocumentTemplates(UUID owner);

    /**
     * 본인의 sources 행을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM sources WHERE owner_id = :owner")
    public void deleteSources(UUID owner);

    /**
     * 본인의 templates 행을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM templates WHERE owner_id = :owner")
    public void deleteTemplates(UUID owner);

    /**
     * 본인의 guids 행을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM guids WHERE owner_id = :owner")
    public void deleteGuids(UUID owner);

    /**
     * 본인의 catchup_users 행을 삭제한다.
     * @param owner 탈퇴 계정
     */
    @Modifying
    @NativeQuery("DELETE FROM catchup_users WHERE user_id = :owner")
    public void deleteAccount(UUID owner);
}
