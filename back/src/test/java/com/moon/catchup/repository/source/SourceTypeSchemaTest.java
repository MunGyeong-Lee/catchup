package com.moon.catchup.repository.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

/** 신규 PostgreSQL 설치의 소스 유형 제약을 검증한다. */
@SpringBootTest(properties = {"spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none"})
public class SourceTypeSchemaTest {
    @Autowired
    private DataSource dataSource;

    /** 구 스키마 객체나 문서의 잘못된 템플릿 외래 키를 발견하면 첫 DDL 전에 중단한다. */
    @Test
    public void stopsBeforeChangingUnmigratedDocuments() throws Exception {
        String script = new ClassPathResource("schema.sql").getContentAsString(StandardCharsets.UTF_8);
        try (Connection connection = this.dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL search_path TO source_type_schema");
                for (String fixture : new String[]{
                        "CREATE TABLE templates (structure jsonb)", "CREATE TABLE templates_v2 (content jsonb)",
                        "CREATE TABLE guids (id bigint)", "CREATE TABLE guid_versions (id bigint)",
                        "CREATE TABLE generation_jobs (id bigint)", "CREATE SEQUENCE generation_event_seq",
                        "CREATE TABLE portfolio_references (id bigint)", "CREATE TABLE writing_preferences (id bigint)"}) {
                    Savepoint beforeFixture = connection.setSavepoint();
                    statement.execute(fixture);
                    Savepoint beforeInit = connection.setSavepoint();
                    SQLException failure = assertThrows(SQLException.class, () -> statement.execute(script));
                    assertTrue(failure.getMessage().contains("Manual template migration required"));
                    connection.rollback(beforeInit);
                    assertTrue(statement.executeQuery("SELECT 1 WHERE to_regclass('catchup_users') IS NULL").next());
                    connection.rollback(beforeFixture);
                }
                statement.execute("""
                        CREATE TABLE templates (template_id bigint PRIMARY KEY, owner_id uuid, document_type text,
                            content jsonb NOT NULL, revision bigint NOT NULL, UNIQUE(template_id, owner_id, document_type))
                        """);
                for (String constraint : new String[]{"", " REFERENCES templates(template_id)",
                        ", FOREIGN KEY(template_id, owner_id, document_type) REFERENCES templates(template_id, owner_id, document_type) ON DELETE CASCADE"}) {
                    Savepoint beforeFixture = connection.setSavepoint();
                    statement.execute("CREATE TABLE documents (owner_id uuid, document_type text, template_id bigint"
                            + constraint + ")");
                    SQLException failure = assertThrows(SQLException.class, () -> statement.execute(script));
                    assertTrue(failure.getMessage().contains("Invalid documents template foreign key"));
                    connection.rollback(beforeFixture);
                }
            } finally {
                connection.rollback();
            }
        }
    }

    /** 신규 설치는 지원하는 일곱 유형을 저장하고 알 수 없는 유형을 거부한다. */
    @Test
    public void acceptsSupportedTypesInFreshSchema() throws Exception {
        try (Connection connection = this.dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL search_path TO source_type_schema");
                statement.execute(new ClassPathResource("schema.sql").getContentAsString(StandardCharsets.UTF_8));
                assertEquals(7, statement.executeUpdate("""
                        INSERT INTO sources(source_type, name, details) VALUES
                            ('CAREER_HISTORY', '이력', '{}'), ('EXPERIENCE', '경험', '{}'),
                            ('CERTIFICATION', '자격증', '{}'), ('TARGET_COMPANY', '지원회사', '{}'),
                            ('REFERENCE', '문체', '{}'), ('OTHER_TEXT', '기타', '{}'), ('GUIDE', '지침', '{}')
                        """));
                assertRejectedType(statement, "UNKNOWN");
                assertRejectedType(statement, "WRITING_STYLE");
                statement.execute("DELETE FROM sources WHERE source_type = 'GUIDE'");
                statement.execute("ALTER TABLE sources DROP CONSTRAINT sources_source_type_check");
                statement.execute("""
                        ALTER TABLE sources ADD CONSTRAINT sources_source_type_check CHECK (
                            source_type IN ('CAREER_HISTORY', 'EXPERIENCE', 'CERTIFICATION',
                                            'TARGET_COMPANY', 'REFERENCE', 'OTHER_TEXT'))
                        """);
                statement.execute(new ClassPathResource("schema.sql").getContentAsString(StandardCharsets.UTF_8));
                assertTrue(statement.executeQuery("SELECT 1 FROM sources HAVING count(*) = 6").next());
                statement.execute("INSERT INTO sources(source_type, name, details) VALUES ('GUIDE', '지침', '{}')");
                assertRejectedType(statement, "UNKNOWN");
                statement.execute("DELETE FROM sources WHERE source_type = 'GUIDE'");
                for (String constraintName : new String[]{"sources_source_type_check", "legacy_source_types", ""}) {
                    statement.execute("ALTER TABLE sources DROP CONSTRAINT sources_source_type_check");
                    statement.execute("""
                            UPDATE sources SET source_type = 'WRITING_STYLE', details = '{"content":"예문"}',
                                updated_at = '2026-01-01T00:00:00Z' WHERE source_id = 5
                            """);
                    if (!constraintName.isEmpty()) {
                        statement.execute("""
                                ALTER TABLE sources ADD CONSTRAINT %s CHECK (
                                    source_type IN ('CAREER_HISTORY', 'EXPERIENCE', 'CERTIFICATION',
                                                    'TARGET_COMPANY', 'WRITING_STYLE', 'OTHER_TEXT'))
                                """.formatted(constraintName));
                    }
                    String script = new ClassPathResource("schema.sql").getContentAsString(StandardCharsets.UTF_8);
                    statement.execute(script);
                    statement.execute(script);
                    assertTrue(statement.executeQuery("""
                            SELECT 1 WHERE to_regclass('templates') IS NOT NULL
                                AND to_regclass('documents') IS NOT NULL
                                AND to_regclass('templates_v2') IS NULL AND to_regclass('guids') IS NULL
                                AND to_regclass('guid_versions') IS NULL AND to_regclass('generation_jobs') IS NULL
                                AND to_regclass('generation_event_seq') IS NULL
                                AND to_regclass('portfolio_references') IS NULL AND to_regclass('writing_preferences') IS NULL
                            """).next());
                    assertTrue(statement.executeQuery("""
                            SELECT 1 FROM sources WHERE source_id = 5 AND source_type = 'REFERENCE'
                                AND details->>'content' = '예문' AND updated_at = '2026-01-01T00:00:00Z'
                                AND details->'referenceScopes' = '["WRITING_STYLE"]'::jsonb
                            """).next());
                    assertRejectedType(statement, "WRITING_STYLE");
                }
            } finally {
                connection.rollback();
            }
        }
    }

    /** 유형이 CHECK 제약 때문에 거부되는지 확인한다. */
    private static void assertRejectedType(Statement statement, String sourceType) throws SQLException {
        Savepoint beforeRejectedType = statement.getConnection().setSavepoint();
        SQLException exception = assertThrows(SQLException.class, () ->
                statement.executeUpdate("INSERT INTO sources(source_type, name, details) VALUES ('%s', '소스', '{}')"
                        .formatted(sourceType)));
        statement.getConnection().rollback(beforeRejectedType);
        assertEquals("23514", exception.getSQLState());
        assertTrue(exception.getMessage().contains("sources_source_type_check"));
    }

}
