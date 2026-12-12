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
    template_id bigint NOT NULL,
    title text NOT NULL,
    status text NOT NULL,
    edit_version bigint NOT NULL DEFAULT 0,
    content jsonb NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 기존 가이드의 편집 버전을 0으로 초기화하고 이미 기록된 버전을 보존한다.
ALTER TABLE guids ADD COLUMN IF NOT EXISTS edit_version bigint NOT NULL DEFAULT 0;

-- 기존 가이드의 JSONB와 공통 정보를 보존하면서 사용하지 않는 구조 버전 컬럼을 제거한다.
ALTER TABLE guids DROP COLUMN IF EXISTS structure_version;
