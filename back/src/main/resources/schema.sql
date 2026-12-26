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

CREATE TABLE IF NOT EXISTS templates (
    template_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_type text NOT NULL,
    title text NOT NULL,
    structure jsonb NOT NULL CHECK (jsonb_typeof(structure) = 'object'),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS guids (
    guid_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    guid_type text NOT NULL CHECK (
        guid_type IN ('RESUME', 'CAREER_DESCRIPTION', 'PORTFOLIO', 'COVER_LETTER')
    ),
    title text NOT NULL,
    status text NOT NULL,
    content jsonb NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 문서별 변경 이력을 원본과 같은 트랜잭션에 저장한다. 등록 순서에는 DB 식별자를 사용한다.
CREATE TABLE IF NOT EXISTS guid_versions (
    version_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    guid_id bigint NOT NULL REFERENCES guids(guid_id) ON DELETE CASCADE,
    title text NOT NULL,
    content jsonb NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    reason text NOT NULL CHECK (reason IN ('INITIAL','MANUAL','GENERATION','REGENERATION','RESTORE')),
    restored_from bigint,
    document_updated_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK ((reason = 'RESTORE') = (restored_from IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS guid_versions_history_idx ON guid_versions(guid_id, version_id DESC);
CREATE UNIQUE INDEX IF NOT EXISTS guid_versions_initial_idx ON guid_versions(guid_id) WHERE reason = 'INITIAL';

-- 원본을 교체할 때 새 UUID를 발급해 생성 접수 시점의 첨부 목록과 비교한다.
CREATE TABLE IF NOT EXISTS portfolio_references (
    reference_id uuid PRIMARY KEY,
    guid_id bigint NOT NULL REFERENCES guids(guid_id) ON DELETE CASCADE,
    file_name text NOT NULL,
    content_type text NOT NULL CHECK (content_type IN ('application/pdf','image/jpeg','image/png','image/webp')),
    byte_size integer NOT NULL CHECK (byte_size BETWEEN 1 AND 20971520),
    original bytea NOT NULL CHECK (octet_length(original) = byte_size),
    analysis_images text[] NOT NULL CHECK (cardinality(analysis_images) BETWEEN 1 AND 10),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS portfolio_references_guid_idx ON portfolio_references(guid_id, created_at, reference_id);

-- 기존 가이드의 JSONB와 공통 정보를 보존하면서 사용하지 않는 구조 버전 컬럼을 제거한다.
ALTER TABLE guids DROP COLUMN IF EXISTS structure_version;

-- guids.template_id를 매핑하는 기존 앱 인스턴스를 모두 교체한 뒤 적용한다.
ALTER TABLE guids DROP COLUMN IF EXISTS template_id;

-- 가이드와 연결 정보가 삭제된 뒤에도 접수 시점의 생성 작업과 입력을 복원한다.
CREATE TABLE IF NOT EXISTS generation_jobs (
    job_id uuid PRIMARY KEY,
    guid_id bigint CONSTRAINT generation_jobs_guid_fk REFERENCES guids(guid_id) ON DELETE SET NULL,
    guid_title text NOT NULL,
    event_id bigint NOT NULL DEFAULT 0,
    requester_id uuid NOT NULL,
    connection_id uuid NOT NULL,
    requested_document_updated_at timestamptz NOT NULL,
    input_snapshot jsonb NOT NULL CHECK (jsonb_typeof(input_snapshot) = 'object'),
    target_key jsonb NOT NULL CHECK (jsonb_typeof(target_key) = 'array' AND target_key <> '[]'::jsonb),
    status text NOT NULL,
    application_status text,
    draft_contents jsonb CHECK (jsonb_typeof(draft_contents) = 'array'),
    failure_reason text CHECK (failure_reason IN ('CONNECTION_UNAVAILABLE', 'USAGE_LIMIT_REACHED', 'GENERATION_FAILED')),
    revision bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT generation_jobs_state_check CHECK (
        (status IN ('QUEUED', 'RUNNING') AND application_status IS NULL AND draft_contents IS NULL AND failure_reason IS NULL)
        OR (status = 'FAILED' AND application_status IS NULL AND draft_contents IS NULL AND failure_reason IS NOT NULL)
        OR (status = 'SUCCEEDED' AND application_status IS NOT NULL AND draft_contents IS NOT NULL
            AND jsonb_array_length(draft_contents) = jsonb_array_length(target_key) AND failure_reason IS NULL)
    )
);

-- 기존 document_id를 이름 변경하면 부분 유일 인덱스의 키도 함께 변경된다.
-- Spring SQL 초기화가 블록 내부의 세미콜론을 나누지 않도록 본문을 작은따옴표로 감싼다.
DO 'BEGIN
    IF EXISTS (
        SELECT 1 FROM pg_attribute
        WHERE attrelid = ''generation_jobs''::regclass AND attname = ''document_id'' AND NOT attisdropped
    ) THEN
        ALTER TABLE generation_jobs RENAME COLUMN document_id TO guid_id;
        ALTER TABLE generation_jobs ALTER COLUMN guid_id DROP NOT NULL;
        ALTER TABLE generation_jobs ADD COLUMN guid_title text;
        UPDATE generation_jobs j SET guid_title = g.title FROM guids g WHERE j.guid_id = g.guid_id;
        UPDATE generation_jobs SET guid_id = NULL, guid_title = ''삭제된 가이드'' WHERE guid_title IS NULL;
        ALTER TABLE generation_jobs ALTER COLUMN guid_title SET NOT NULL;
        ALTER TABLE generation_jobs ADD CONSTRAINT generation_jobs_guid_fk
            FOREIGN KEY (guid_id) REFERENCES guids(guid_id) ON DELETE SET NULL;
    END IF;
END';

-- 기존 작업의 0은 실시간 이벤트를 발행하지 않은 이력이다. 이후의 전이는 1부터 번호를 할당한다.
CREATE SEQUENCE IF NOT EXISTS generation_event_seq AS bigint START WITH 1;
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS draft_evidence jsonb;
-- 최초 전환에서만 기존 두 상태의 CHECK를 확장한다.
DO 'BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = ''generation_jobs''::regclass
                   AND conname = ''generation_jobs_application_result_check'') THEN
        ALTER TABLE generation_jobs DROP CONSTRAINT IF EXISTS generation_jobs_application_status_check;
        ALTER TABLE generation_jobs ADD CONSTRAINT generation_jobs_application_result_check
            CHECK (application_status IN (''APPLIED'', ''EDIT_CONFLICT'', ''OMITTED''));
    END IF;
END';
ALTER TABLE generation_jobs ADD COLUMN IF NOT EXISTS event_id bigint NOT NULL DEFAULT 0;
CREATE INDEX IF NOT EXISTS generation_jobs_requester_event_idx ON generation_jobs (requester_id, event_id);
CREATE INDEX IF NOT EXISTS generation_jobs_requester_order_idx ON generation_jobs (requester_id, created_at DESC, job_id DESC);
CREATE INDEX IF NOT EXISTS generation_jobs_guid_status_idx ON generation_jobs (guid_id, status);

-- 대상이 많아도 B-tree 항목 크기 제한에 걸리지 않도록 정규화한 목록을 고정 길이로 인덱싱한다.
CREATE UNIQUE INDEX IF NOT EXISTS generation_jobs_active_target_unique
    ON generation_jobs (requester_id, guid_id, sha256(target_key::text::bytea))
    WHERE status IN ('QUEUED', 'RUNNING');

-- 복구 스캔은 접수 순서로 대기 행만 읽는다.
CREATE INDEX IF NOT EXISTS generation_jobs_queued_order_idx
    ON generation_jobs (created_at, job_id)
    WHERE status = 'QUEUED';

-- 소유자가 없는 기존 행은 관리자 이관 전까지 어느 로그인 계정에도 표시하지 않는다.
-- 이미지는 가이드, 첨부는 소스, 레퍼런스와 버전은 가이드 FK로 부모의 소유권을 상속한다.
ALTER TABLE sources ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES catchup_users(user_id);
ALTER TABLE templates ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES catchup_users(user_id);
ALTER TABLE guids ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES catchup_users(user_id);
ALTER TABLE upload_attempts ADD COLUMN IF NOT EXISTS owner_id uuid REFERENCES catchup_users(user_id);
CREATE INDEX IF NOT EXISTS sources_owner_order_idx ON sources(owner_id, created_at DESC, source_id DESC);
CREATE INDEX IF NOT EXISTS templates_owner_order_idx ON templates(owner_id, created_at DESC, template_id DESC);
CREATE INDEX IF NOT EXISTS guids_owner_order_idx ON guids(owner_id, created_at DESC, guid_id DESC);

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

-- 통합 시 대상 계정의 설정을 유지하고 탈퇴하는 원본 계정의 설정만 제거한다.
CREATE TABLE IF NOT EXISTS writing_preferences (
    user_id uuid PRIMARY KEY REFERENCES catchup_users(user_id) ON DELETE CASCADE,
    revision uuid NOT NULL,
    instructions jsonb NOT NULL,
    templates jsonb NOT NULL,
    favorites jsonb NOT NULL
);

-- JSONB는 두 편집 구조의 배열 순서를 보존하고 버전과 최상위 구조를 DB에서도 검사한다.
CREATE TABLE IF NOT EXISTS templates_v2 (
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
        REFERENCES templates_v2(template_id, owner_id, document_type) ON DELETE SET NULL (template_id)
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
