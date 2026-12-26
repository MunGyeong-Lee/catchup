-- #177 구 스키마 전용이다. #259 수동 이관을 시작한 뒤 또는 신규 설치에서는 실행하지 않는다.
-- 관리자가 단일 사용자 설치의 소유자를 확인한 후 psql로만 실행한다.
-- 자동 초기화 대상에 포함하지 않는다. 실행 방법은 177-local-owner-migration.md 참고.
\set ON_ERROR_STOP on
\if :{?legacy_requester_id}
\else
    \set legacy_requester_id ''
\endif

BEGIN;
SET LOCAL lock_timeout = '5s';
DO $$
BEGIN
    IF to_regclass('guids') IS NULL OR to_regclass('generation_jobs') IS NULL
        OR NOT EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass('templates')
                       AND attname = 'structure' AND NOT attisdropped)
        OR EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass('templates')
                   AND attname IN ('content', 'revision') AND NOT attisdropped) THEN
        RAISE EXCEPTION 'Owner transfer requires the legacy schema before #259 cutover';
    END IF;
END $$;

CREATE TEMP TABLE local_owner_transfer ON COMMIT DROP AS
SELECT :'owner_id'::uuid AS owner_id, :'owner_email'::text AS owner_email,
       NULLIF(:'legacy_requester_id', '')::uuid AS legacy_requester_id;

LOCK TABLE catchup_users, sources, templates, guids, upload_attempts, generation_jobs
    IN SHARE ROW EXCLUSIVE MODE;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM catchup_users u JOIN pg_temp.local_owner_transfer t
            ON u.user_id = t.owner_id AND u.email = t.owner_email
    ) THEN
        RAISE EXCEPTION 'Owner UUID and registered email must match';
    END IF;

    IF EXISTS (
        SELECT 1 FROM catchup_users u JOIN pg_temp.local_owner_transfer t ON u.user_id = t.legacy_requester_id
    ) THEN
        RAISE EXCEPTION 'Cannot transfer history from an existing account';
    END IF;

    IF EXISTS (
        SELECT 1 FROM generation_jobs j
        JOIN pg_temp.local_owner_transfer t ON t.legacy_requester_id = j.requester_id
        LEFT JOIN guids g ON g.guid_id = j.guid_id
        WHERE j.status IN ('QUEUED', 'RUNNING') OR g.owner_id <> t.owner_id
    ) THEN
        RAISE EXCEPTION 'Cannot transfer active jobs or another account''s documents';
    END IF;
END
$$;

-- 완료된 요청의 재시도 결과도 해당 소스와 함께 이관한다. 미완료 예약은 시스템 복구 대상이다.
UPDATE upload_attempts a SET owner_id = t.owner_id
FROM pg_temp.local_owner_transfer t, sources s
WHERE a.owner_id IS NULL AND s.source_id = a.source_id AND s.owner_id IS NULL;

UPDATE sources SET owner_id = t.owner_id FROM pg_temp.local_owner_transfer t WHERE sources.owner_id IS NULL;
UPDATE templates SET owner_id = t.owner_id FROM pg_temp.local_owner_transfer t WHERE templates.owner_id IS NULL;
UPDATE guids SET owner_id = t.owner_id FROM pg_temp.local_owner_transfer t WHERE guids.owner_id IS NULL;

-- 명시한 기존 요청자의 종료된 이력만 이관한다. 과거 완료 알림은 새 세션에 재전송하지 않는다.
UPDATE generation_jobs j SET requester_id = t.owner_id, event_id = 0
FROM pg_temp.local_owner_transfer t WHERE j.requester_id = t.legacy_requester_id;
COMMIT;
