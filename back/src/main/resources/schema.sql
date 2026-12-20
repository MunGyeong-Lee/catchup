-- 최종 DB 구조를 초기화한다. 재실행 시 기존 테이블과 데이터를 유지한다.
CREATE TABLE IF NOT EXISTS sources (
    source_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_type text NOT NULL CONSTRAINT sources_source_type_check CHECK (
        source_type IN ('CAREER_HISTORY', 'EXPERIENCE', 'CERTIFICATION', 'TARGET_COMPANY', 'WRITING_STYLE', 'OTHER_TEXT')
    ),
    name text NOT NULL,
    details jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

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
    document_id bigint NOT NULL CHECK (document_id > 0),
    requester_id uuid NOT NULL,
    connection_id uuid NOT NULL,
    requested_document_updated_at timestamptz NOT NULL,
    input_snapshot jsonb NOT NULL CHECK (jsonb_typeof(input_snapshot) = 'object'),
    target_key jsonb NOT NULL CHECK (jsonb_typeof(target_key) = 'array' AND target_key <> '[]'::jsonb),
    status text NOT NULL,
    application_status text CHECK (application_status IN ('APPLIED', 'EDIT_CONFLICT')),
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

-- 대상이 많아도 B-tree 항목 크기 제한에 걸리지 않도록 정규화한 목록을 고정 길이로 인덱싱한다.
CREATE UNIQUE INDEX IF NOT EXISTS generation_jobs_active_target_unique
    ON generation_jobs (requester_id, document_id, sha256(target_key::text::bytea))
    WHERE status IN ('QUEUED', 'RUNNING');

-- 복구 스캔은 접수 순서로 대기 행만 읽는다.
CREATE INDEX IF NOT EXISTS generation_jobs_queued_order_idx
    ON generation_jobs (created_at, job_id)
    WHERE status = 'QUEUED';
