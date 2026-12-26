-- 수동 전환 전용. 서비스 중지, 백업, 대체 기능 및 공유 저장소 검토 후에만 사용한다.
-- 오류 시 중단하는 단일 트랜잭션에서 search_path를 대상 스키마 하나로 한정한다.
-- 명시적 승인 값은 같은 트랜잭션에서 다음과 같이 지정한다.
-- SELECT set_config('catchup.apply_259', current_schema() || ':' || pg_current_xact_id(), true);
-- 두 결과를 별도로 보관하고 보존 자료를 확인한 뒤에만 커밋한다. 이상 시 롤백한다.
-- 후보는 상대 키이며 외부 저장소 삭제나 정리 예약을 수행하지 않는다.
DO $migration$
DECLARE
    template_table regclass;
    already_migrated boolean;
    -- ECMAScript String.trim의 WhiteSpace와 LineTerminator 전체 집합.
    trim_chars CONSTANT text := U&'\0009\000A\000B\000C\000D\0020\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000\FEFF';
BEGIN
    IF pg_my_temp_schema() <> 0 OR current_schema() IS NULL OR current_schemas(false) <> ARRAY[current_schema()]
        OR current_setting('catchup.apply_259', true) IS DISTINCT FROM
            current_schema() || ':' || pg_current_xact_id() THEN
        RAISE EXCEPTION 'Explicit schema and transaction approval required for #259';
    END IF;

    LOCK TABLE templates, documents, upload_attempts, withdrawal_cleanup IN ACCESS EXCLUSIVE MODE NOWAIT;
    already_migrated := NOT EXISTS (
        SELECT FROM unnest(ARRAY['guids','guid_versions','generation_jobs','portfolio_references',
            'writing_preferences','generation_event_seq','templates_v2']) relation WHERE to_regclass(relation) IS NOT NULL
    );
    IF already_migrated THEN
        template_table := 'templates'::regclass;
    ELSE
        LOCK TABLE catchup_users, guids, guid_versions, generation_jobs, portfolio_references, writing_preferences,
            templates_v2, document_sources, document_assets, sources, attachments, document_image_cleanup
            IN ACCESS EXCLUSIVE MODE NOWAIT;
        template_table := 'templates_v2'::regclass;
    END IF;

    IF EXISTS (SELECT FROM upload_attempts CROSS JOIN LATERAL string_to_table(object_keys, chr(10)) AS line(key)
               WHERE ltrim(line.key, E' \t\r') LIKE 'guid-images/%') THEN
        RAISE EXCEPTION 'Stop services and verify unresolved legacy upload attempts before migration';
    END IF;

    -- 전환 후 탈퇴 처리기가 해석할 수 없는 예약은 수정하지 않는다.
    IF EXISTS (SELECT FROM withdrawal_cleanup WHERE target <> 'ai'
               AND target !~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$') THEN
        RAISE EXCEPTION 'Stop services and verify unresolved legacy withdrawal cleanup before migration';
    END IF;

    -- 이름 변경 전후 모두 동일한 복합 FK 하나만 허용한다. 추가 CASCADE도 문서를 지울 수 있다.
    IF NOT EXISTS (
        SELECT FROM pg_attribute WHERE attrelid = template_table AND NOT attisdropped AND attnotnull
            AND ((attname = 'revision' AND atttypid = 'bigint'::regtype)
              OR (attname = 'content' AND atttypid = 'jsonb'::regtype))
        HAVING count(*) = 2
    ) THEN
        RAISE EXCEPTION 'Invalid template columns';
    END IF;
    IF NOT EXISTS (
        SELECT FROM pg_constraint fk
        WHERE fk.contype = 'f' AND fk.conrelid = 'documents'::regclass AND fk.confrelid = template_table
        HAVING count(*) = 1 AND bool_and(
            fk.convalidated AND coalesce((to_jsonb(fk)->>'conenforced')::boolean, true)
            AND fk.confdeltype = 'n' AND fk.confdelsetcols = ARRAY[fk.conkey[1]]
            AND cardinality(fk.conkey) = 3
            AND ARRAY(
                SELECT src.attname::text
                FROM unnest(fk.conkey, fk.confkey) WITH ORDINALITY AS pair(src_num, dst_num, position)
                JOIN pg_attribute src ON src.attrelid = fk.conrelid AND src.attnum = pair.src_num
                JOIN pg_attribute dst ON dst.attrelid = fk.confrelid AND dst.attnum = pair.dst_num
                WHERE src.attname = dst.attname
                ORDER BY pair.position
            ) = ARRAY['template_id', 'owner_id', 'document_type']
        )
    ) THEN
        RAISE EXCEPTION 'Invalid documents template foreign key';
    END IF;

    IF already_migrated THEN
        CREATE TABLE migration_259_images (guid_id bigint, version_id bigint, object_key text, disposition text);
        PERFORM set_config('catchup.completed_259', pg_current_xact_id()::text, true);
        RETURN;
    END IF;

    IF EXISTS (SELECT FROM generation_jobs WHERE status IN ('QUEUED', 'RUNNING')) THEN
        RAISE EXCEPTION 'Active generation jobs prevent migration';
    END IF;

    IF EXISTS (SELECT FROM writing_preferences p LEFT JOIN catchup_users u USING (user_id)
               WHERE u.user_id IS NULL) THEN
        RAISE EXCEPTION 'Unknown writing preference owner';
    END IF;
    IF EXISTS (SELECT FROM writing_preferences WHERE jsonb_typeof(instructions) IS DISTINCT FROM 'object')
        OR EXISTS (SELECT FROM writing_preferences CROSS JOIN LATERAL jsonb_each(instructions) field
                   WHERE field.key NOT IN ('tone','design','rules','exclusions')
                      OR jsonb_typeof(field.value) NOT IN ('string','null')) THEN
        RAISE EXCEPTION 'Invalid writing instructions';
    END IF;

    -- front/src/guideSource.js의 personalInstructions와 같은 순서와 공백 처리로 원본을 고정한다.
    CREATE TABLE migration_259_guides AS
    SELECT user_id AS owner_id, string_agg(label || ' · ' || body, chr(10) ORDER BY position_no) AS content
    FROM writing_preferences p
    CROSS JOIN LATERAL (VALUES
        (1, '문체', btrim(p.instructions ->> 'tone', trim_chars)),
        (2, '디자인', btrim(p.instructions ->> 'design', trim_chars)),
        (3, '작성 방향', btrim(p.instructions ->> 'rules', trim_chars)),
        (4, '제외 표현', btrim(p.instructions ->> 'exclusions', trim_chars))
    ) fields(position_no, label, body)
    WHERE body <> ''
    GROUP BY user_id;

    INSERT INTO sources(owner_id, source_type, name, details)
    SELECT g.owner_id, 'GUIDE', '개인 작성 지침', jsonb_build_object('content', g.content)
    FROM migration_259_guides g
    WHERE NOT EXISTS (SELECT FROM sources s WHERE s.owner_id = g.owner_id AND s.source_type = 'GUIDE'
                      AND s.details -> 'content' = to_jsonb(g.content));

    IF EXISTS (SELECT owner_id, to_jsonb(content) FROM migration_259_guides
               EXCEPT SELECT owner_id, details -> 'content' FROM sources WHERE source_type = 'GUIDE') THEN
        RAISE EXCEPTION 'Missing migrated writing instructions';
    END IF;
    DROP TABLE migration_259_guides;

    -- 제한 계정에도 동작하도록 같은 트랜잭션에서만 작업 테이블을 만들고 결과 조회 후 제거한다.
    CREATE TABLE migration_259_images AS
    WITH snapshots AS (
        SELECT guid_id, owner_id, NULL::bigint AS version_id, content FROM guids
        UNION ALL
        SELECT g.guid_id, g.owner_id, v.version_id, v.content FROM guid_versions v JOIN guids g USING (guid_id)
    ), images AS (
        SELECT guid_id, owner_id, version_id, image ->> 'imageId' AS image_id
        FROM snapshots CROSS JOIN LATERAL jsonb_array_elements(
            CASE WHEN jsonb_typeof(content -> 'images') = 'array' THEN content -> 'images'
                 WHEN content ? 'images' THEN '[null]'::jsonb ELSE '[]'::jsonb END
        ) image
    ), keys AS (
        SELECT guid_id, version_id, owner_id,
            CASE WHEN guid_id > 0 AND image_id ~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$'
                 THEN 'guid-images/' || guid_id || '/' || image_id || '.png' END AS object_key
        FROM images
    ), retained AS (
        SELECT object_key AS reference FROM attachments
        UNION ALL SELECT object_keys FROM upload_attempts
        UNION ALL SELECT target FROM withdrawal_cleanup
        UNION ALL SELECT object_key FROM document_assets
        UNION ALL SELECT object_key FROM document_image_cleanup
        UNION ALL SELECT content::text FROM documents
        UNION ALL SELECT content::text FROM templates_v2
        UNION ALL SELECT details::text FROM sources
    )
    SELECT guid_id, version_id, object_key,
        CASE WHEN owner_id IS NULL OR object_key IS NULL THEN 'unknown'
             WHEN EXISTS (SELECT FROM retained WHERE strpos(reference, keys.object_key) > 0)
                 THEN 'protected'
             ELSE 'candidate' END AS disposition
    FROM keys;

    DROP TABLE generation_jobs, portfolio_references, guid_versions, guids, writing_preferences, templates;
    DROP SEQUENCE generation_event_seq;
    ALTER TABLE templates_v2 RENAME TO templates;
    ALTER SEQUENCE templates_v2_template_id_seq RENAME TO templates_template_id_seq;
    PERFORM set_config('catchup.completed_259', pg_current_xact_id()::text, true);
END
$migration$;

-- 현재본의 version_id는 NULL이다. 버전 간 중복은 아래 후보 조회에서만 제거한다.
SELECT guid_id, version_id, object_key, disposition FROM migration_259_images
ORDER BY guid_id, version_id NULLS FIRST, object_key;
SELECT DISTINCT object_key FROM migration_259_images WHERE disposition = 'candidate' ORDER BY object_key;
DO $cleanup$
BEGIN
    IF current_setting('catchup.completed_259', true) IS DISTINCT FROM pg_current_xact_id()::text THEN
        RAISE EXCEPTION 'Migration did not complete in this transaction';
    END IF;
    DROP TABLE migration_259_images;
END
$cleanup$;
