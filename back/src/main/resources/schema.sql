-- 구 자료나 불완전한 수동 이관이 남아 있으면 첫 DDL 전에 중단한다.
DO 'BEGIN
    IF to_regclass(''guids'') IS NOT NULL OR to_regclass(''guid_versions'') IS NOT NULL
        OR to_regclass(''generation_jobs'') IS NOT NULL OR to_regclass(''generation_event_seq'') IS NOT NULL
        OR to_regclass(''portfolio_references'') IS NOT NULL OR to_regclass(''writing_preferences'') IS NOT NULL
        OR to_regclass(''templates_v2'') IS NOT NULL OR
        (to_regclass(''templates'') IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass(''templates'')
                AND NOT attisdropped AND attnotnull
                AND ((attname = ''revision'' AND atttypid = ''bigint''::regtype)
                    OR (attname = ''content'' AND atttypid = ''jsonb''::regtype))
            HAVING count(*) = 2
        )) THEN
        RAISE EXCEPTION ''Manual template migration required'';
    END IF;
    -- 테이블 이름 변경 후에도 FK 대상과 소유자·유형 매핑, 삭제 시 해제할 열이 일치해야 한다.
    IF to_regclass(''documents'') IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM pg_constraint fk
        WHERE fk.contype = ''f'' AND fk.convalidated
            AND coalesce((to_jsonb(fk)->>''conenforced'')::boolean, true)
            AND fk.conrelid = to_regclass(''documents'') AND fk.confrelid = to_regclass(''templates'')
            AND fk.confdeltype = ''n'' AND fk.confdelsetcols = ARRAY[fk.conkey[1]]
            AND ARRAY(
                SELECT src.attname::text
                FROM unnest(fk.conkey, fk.confkey) WITH ORDINALITY AS pair(src_num, dst_num, position)
                JOIN pg_attribute src ON src.attrelid = fk.conrelid AND src.attnum = pair.src_num
                JOIN pg_attribute dst ON dst.attrelid = fk.confrelid AND dst.attnum = pair.dst_num
                WHERE src.attname = dst.attname
                ORDER BY pair.position
            ) = ARRAY[''template_id'', ''owner_id'', ''document_type'']
    ) THEN
        RAISE EXCEPTION ''Invalid documents template foreign key'';
    END IF;
END';

CREATE TABLE IF NOT EXISTS catchup_users (
    user_id uuid PRIMARY KEY,
    email text UNIQUE CHECK (email = lower(email)),
    password_hash text,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 소셜 계정의 연락처와 일반 계정의 비밀번호를 구분한다.
ALTER TABLE catchup_users ALTER COLUMN email DROP NOT NULL, ALTER COLUMN password_hash DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS name varchar(50), ADD COLUMN IF NOT EXISTS profile_image_url text;
DO 'BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = ''catchup_users''::regclass AND conname = ''catchup_users_password_email_check''
    ) THEN
        ALTER TABLE catchup_users DROP CONSTRAINT IF EXISTS catchup_users_credentials_check,
            ADD CONSTRAINT catchup_users_password_email_check CHECK (password_hash IS NULL OR email IS NOT NULL);
    END IF;
END';

CREATE TABLE IF NOT EXISTS catchup_social_accounts (
    social_account_id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES catchup_users(user_id) ON DELETE CASCADE,
    provider text NOT NULL CHECK (provider IN ('GOOGLE', 'KAKAO', 'NAVER')),
    subject text NOT NULL CHECK (btrim(subject) <> ''),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (provider, subject),
    UNIQUE (user_id, provider)
);

CREATE TABLE IF NOT EXISTS catchup_sessions (
    session_id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES catchup_users(user_id) ON DELETE CASCADE,
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS catchup_session_expiry_idx ON catchup_sessions(expires_at);

-- 최종 DB 구조를 초기화한다. 재실행 시 기존 테이블과 데이터를 유지한다.
CREATE TABLE IF NOT EXISTS sources (
    source_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_type text NOT NULL CONSTRAINT sources_source_type_check CHECK (
        source_type IN ('CAREER_HISTORY', 'EXPERIENCE', 'CERTIFICATION', 'TARGET_COMPANY', 'REFERENCE', 'OTHER_TEXT', 'GUIDE')
    ),
    name text NOT NULL,
    details jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 기존 ID, 시각, 가이드 연결을 유지하며 유형과 범위만 한 트랜잭션에서 변경한다.
DO 'DECLARE
    legacy_check text;
BEGIN
    -- 이름이 달라도 source_type 단일 열의 이전 유형 목록 제약만 교체한다.
    FOR legacy_check IN
        SELECT conname FROM pg_constraint
        WHERE conrelid = ''sources''::regclass AND contype = ''c''
            AND conkey = ARRAY[(SELECT attnum FROM pg_attribute
                WHERE attrelid = ''sources''::regclass AND attname = ''source_type'')]
            AND (pg_get_constraintdef(oid) LIKE ''%WRITING_STYLE%''
                OR (pg_get_constraintdef(oid) LIKE ''%REFERENCE%''
                    AND pg_get_constraintdef(oid) NOT LIKE ''%GUIDE%''))
            AND pg_get_constraintdef(oid) LIKE ''%CAREER_HISTORY%''
    LOOP
        EXECUTE format(''ALTER TABLE sources DROP CONSTRAINT %I'', legacy_check);
    END LOOP;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conrelid = ''sources''::regclass
            AND conname = ''sources_source_type_check''
    ) THEN
        UPDATE sources SET source_type = ''REFERENCE'',
            details = details || jsonb_build_object(''referenceScopes'', jsonb_build_array(''WRITING_STYLE''))
            WHERE source_type = ''WRITING_STYLE'';
        ALTER TABLE sources ADD CONSTRAINT sources_source_type_check CHECK (
            source_type IN (''CAREER_HISTORY'', ''EXPERIENCE'', ''CERTIFICATION'', ''TARGET_COMPANY'', ''REFERENCE'', ''OTHER_TEXT'', ''GUIDE'')
        );
    END IF;
END';

CREATE TABLE IF NOT EXISTS upload_attempts (
    request_id uuid PRIMARY KEY,
    object_keys text NOT NULL,
    source_id bigint REFERENCES sources(source_id),
    target_source_id bigint,
    completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS attachments (
    attachment_id uuid PRIMARY KEY,
    source_id bigint NOT NULL REFERENCES sources(source_id),
    original_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes bigint NOT NULL CHECK (size_bytes > 0),
    object_key text NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS attachments_source_index
    ON attachments(source_id);

CREATE INDEX IF NOT EXISTS upload_attempts_source_index
    ON upload_attempts(source_id);

-- 소유자가 없는 기존 행은 관리자 이관 전까지 어느 로그인 계정에도 표시하지 않는다.
ALTER TABLE sources ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES catchup_users(user_id);
ALTER TABLE upload_attempts ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES catchup_users(user_id);
CREATE INDEX IF NOT EXISTS sources_owner_order_idx ON sources(owner_id, created_at DESC, source_id DESC);

-- 세션 종료와 연동 해제 시 해당 탈퇴 확인도 함께 폐기한다.
CREATE TABLE IF NOT EXISTS withdrawal_proofs (
    session_id uuid PRIMARY KEY REFERENCES catchup_sessions(session_id) ON DELETE CASCADE,
    token uuid NOT NULL,
    social_account_id uuid REFERENCES catchup_social_accounts(social_account_id) ON DELETE CASCADE,
    expires_at timestamptz NOT NULL
);

-- 계정 삭제 커밋 후에도 외부 저장소 정리 대상만 보존한다.
CREATE TABLE IF NOT EXISTS withdrawal_cleanup (
    user_id uuid NOT NULL,
    target text NOT NULL,
    PRIMARY KEY (user_id, target)
);

-- 유지된 회원이 탈퇴하면 통합 이력도 함께 삭제한다. 소셜 식별자와 인증값은 남기지 않는다.
CREATE TABLE IF NOT EXISTS account_merge_history (
    merge_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES catchup_users(user_id) ON DELETE CASCADE,
    provider text NOT NULL,
    merged_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 분석 캐시와 편집본은 원본 소스의 소유권과 삭제 수명을 따른다.
ALTER TABLE sources ADD COLUMN IF NOT EXISTS analysis_job uuid;
ALTER TABLE sources ADD COLUMN IF NOT EXISTS analysis_requested_at timestamptz;
ALTER TABLE sources ADD COLUMN IF NOT EXISTS reference_generation uuid;
ALTER TABLE sources ADD COLUMN IF NOT EXISTS analysis_version integer;
ALTER TABLE sources ADD COLUMN IF NOT EXISTS analysis_status text;
ALTER TABLE sources ADD COLUMN IF NOT EXISTS analysis_key text;
ALTER TABLE sources ADD COLUMN IF NOT EXISTS analysis_result jsonb;
ALTER TABLE sources ADD COLUMN IF NOT EXISTS analysis_edit jsonb;
CREATE INDEX IF NOT EXISTS sources_analysis_cache ON sources(owner_id, analysis_key) WHERE analysis_key IS NOT NULL;

-- JSONB는 두 편집 구조의 배열 순서를 보존하고 버전과 최상위 구조를 DB에서도 검사한다.
CREATE TABLE IF NOT EXISTS templates (
    template_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES catchup_users(user_id),
    title text NOT NULL CHECK (btrim(title) <> ''),
    document_type text NOT NULL CHECK (document_type IN ('RESUME', 'CAREER_DESCRIPTION', 'PORTFOLIO')),
    content jsonb NOT NULL CHECK ((content @> '{"schemaVersion":1}' AND
        jsonb_typeof(content->'pages') = 'array' AND NOT jsonb_exists(content, 'questions')) IS TRUE),
    revision bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (template_id, owner_id, document_type)
);

CREATE TABLE IF NOT EXISTS documents (
    document_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES catchup_users(user_id),
    title text NOT NULL CHECK (btrim(title) <> ''),
    document_type text NOT NULL CHECK (document_type IN ('RESUME', 'CAREER_DESCRIPTION', 'PORTFOLIO', 'COVER_LETTER')),
    template_id bigint,
    content jsonb NOT NULL CHECK ((content @> '{"schemaVersion":1}' AND
        CASE WHEN document_type = 'COVER_LETTER' THEN
            jsonb_typeof(content->'questions') = 'array' AND NOT jsonb_exists(content, 'pages')
        ELSE jsonb_typeof(content->'pages') = 'array' AND NOT jsonb_exists(content, 'questions') END) IS TRUE),
    revision bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (document_id, owner_id),
    -- PostgreSQL의 열 지정 SET NULL로 복사한 문서의 소유자와 유형은 유지한다.
    FOREIGN KEY (template_id, owner_id, document_type)
        REFERENCES templates(template_id, owner_id, document_type) ON DELETE SET NULL (template_id)
);

-- 연결에 기록한 유형과 소유자가 원본과 일치해야 GUIDE 부분 인덱스를 우회할 수 없다.
CREATE UNIQUE INDEX IF NOT EXISTS sources_document_fk_idx ON sources(source_id, owner_id, source_type);
CREATE TABLE IF NOT EXISTS document_sources (
    document_id bigint NOT NULL,
    source_id bigint NOT NULL,
    owner_id uuid NOT NULL,
    source_type text NOT NULL,
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (document_id, source_id),
    UNIQUE (document_id, sort_order),
    FOREIGN KEY (document_id, owner_id) REFERENCES documents(document_id, owner_id) ON DELETE CASCADE,
    FOREIGN KEY (source_id, owner_id, source_type) REFERENCES sources(source_id, owner_id, source_type) ON DELETE CASCADE
);
CREATE UNIQUE INDEX IF NOT EXISTS document_single_guide_idx ON document_sources(document_id) WHERE source_type = 'GUIDE';

CREATE TABLE IF NOT EXISTS document_assets (
    asset_id uuid PRIMARY KEY,
    document_id bigint NOT NULL,
    owner_id uuid NOT NULL,
    object_key text NOT NULL UNIQUE,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes bigint NOT NULL CHECK (size_bytes > 0),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (document_id, owner_id) REFERENCES documents(document_id, owner_id) ON DELETE CASCADE
);

-- 문서 저장 롤백과 원본 삭제 뒤에도 남아야 하므로 문서 FK를 두지 않는다.
-- 다른 스키마나 버킷의 예약을 가져온 경우 현재 환경의 객체를 삭제하지 않는다.
CREATE TABLE IF NOT EXISTS document_image_cleanup (
    object_key text PRIMARY KEY CHECK (object_key ~ '^document-images/[1-9][0-9]*/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$'),
    schema_name text NOT NULL,
    bucket text NOT NULL,
    key_prefix text NOT NULL
);
