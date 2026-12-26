package com.moon.catchup.repository.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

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

    /** 신규 설치는 지원하는 일곱 유형을 저장하고 알 수 없는 유형을 거부한다. */
    @Test
    public void acceptsSupportedTypesInFreshSchema() throws Exception {
        String schema = "source_type_schema_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = this.dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            String originalSchema = connection.getSchema();
            statement.execute("CREATE SCHEMA " + schema);
            try {
                connection.setSchema(schema);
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
                            SELECT 1 FROM sources WHERE source_id = 5 AND source_type = 'REFERENCE'
                                AND details->>'content' = '예문' AND updated_at = '2026-01-01T00:00:00Z'
                                AND details->'referenceScopes' = '["WRITING_STYLE"]'::jsonb
                            """).next());
                    assertRejectedType(statement, "WRITING_STYLE");
                }
            } finally {
                connection.setSchema(originalSchema);
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    /** 유형이 CHECK 제약 때문에 거부되는지 확인한다. */
    private static void assertRejectedType(Statement statement, String sourceType) {
        SQLException exception = assertThrows(SQLException.class, () ->
                statement.executeUpdate("INSERT INTO sources(source_type, name, details) VALUES ('%s', '소스', '{}')"
                        .formatted(sourceType)));
        assertEquals("23514", exception.getSQLState());
        assertTrue(exception.getMessage().contains("sources_source_type_check"));
    }

}
