package com.moon.catchup.repository.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Statement;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

/** 폐기용 DB에서 수동 전환의 승인 경계와 보존 대상을 검증한다. */
@SpringBootTest(properties = {"spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none"})
public class DocumentMigrationTest {
    @Autowired
    private DataSource dataSource;

    /** 승인 없는 실행을 거부하고 버전별 키 대조 및 템플릿 참조 보존을 검증한다. */
    @Test
    public void migratesOnlyApprovedLegacyData() throws Exception {
        String migration = Files.readString(Path.of("259-document-migration.sql"));
        String schema = new ClassPathResource("schema.sql").getContentAsString(StandardCharsets.UTF_8);
        try (Connection connection = this.dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL search_path TO legacy_jobs");
                statement.execute(schema);
                boolean finalSchema = statement.executeQuery("SELECT 1 WHERE to_regclass('guids') IS NULL").next();
                if (finalSchema) {
                    createLegacyTables(statement);
                }
                insertFixtures(statement);
                insertWritingPreferences(statement);
                String preservedRows = getPreservedRows(statement, "templates_v2", 0);
                Savepoint beforeApproval = connection.setSavepoint();
                SQLException refusal = assertThrows(SQLException.class, () -> statement.execute(migration));
                assertTrue(refusal.getMessage().contains("approval required"));
                connection.rollback(beforeApproval);
                statement.execute("""
                        SELECT set_config('catchup.apply_259', current_schema() || ':' || pg_current_xact_id(), true)
                        """);
                assertPreferenceFailure(connection, statement, migration,
                        "UPDATE writing_preferences SET instructions = '{\"tone\":42}'", "Invalid writing instructions");
                assertPreferenceFailure(connection, statement, migration, """
                        ALTER TABLE writing_preferences DROP CONSTRAINT writing_preferences_user_id_fkey;
                        UPDATE writing_preferences SET user_id = gen_random_uuid()
                        """, "Unknown writing preference owner");
                assertPreferenceFailure(connection, statement, migration, """
                        CREATE FUNCTION skip_guide() RETURNS trigger LANGUAGE plpgsql AS
                            'BEGIN RETURN NULL; END';
                        CREATE TRIGGER skip_guide BEFORE INSERT ON sources FOR EACH ROW EXECUTE FUNCTION skip_guide()
                        """, "Missing migrated writing instructions");
                assertMigrationGuards(connection, statement, migration, "templates_v2");
                Savepoint approved = connection.setSavepoint();
                statement.execute("DROP SEQUENCE generation_event_seq");
                SQLException missingSequence = assertThrows(SQLException.class, () -> statement.execute(migration));
                assertEquals("42P01", missingSequence.getSQLState());
                connection.rollback(approved);
                assertEquals(preservedRows, getPreservedRows(statement, "templates_v2", 0));
                assertTrue(statement.executeQuery("SELECT 1 FROM guids HAVING count(*) = 2").next());
                statement.execute(migration);
                assertTrue(statement.getMoreResults());
                try (ResultSet inventory = statement.getResultSet()) {
                    int count = 0;
                    while (inventory.next()) {
                        count++;
                        String expected = switch (count) {
                            case 1, 6, 7 -> "candidate";
                            case 2, 3, 4, 5 -> "protected";
                            default -> "unknown";
                        };
                        assertEquals(expected, inventory.getString("disposition"));
                        if (count == 6 || count == 7) {
                            assertEquals(1, inventory.getLong("version_id"));
                        }
                    }
                    assertEquals(9, count);
                }
                assertTrue(statement.getMoreResults());
                try (ResultSet candidates = statement.getResultSet()) {
                    for (int suffix : new int[]{1, 6}) {
                        assertTrue(candidates.next());
                        assertEquals("guid-images/1/00000000-0000-0000-0000-00000000000" + suffix + ".png",
                                candidates.getString(1));
                    }
                    assertFalse(candidates.next());
                }
                if (finalSchema) {
                    statement.execute(schema);
                }
                assertMigrationGuards(connection, statement, migration, "templates");
                long newGuideId = getNewGuideId(statement);
                assertEquals(preservedRows, getPreservedRows(statement, "templates", newGuideId));
                statement.execute(migration);
                assertTrue(statement.getMoreResults());
                assertFalse(statement.getResultSet().next());
                assertTrue(statement.getMoreResults());
                assertFalse(statement.getResultSet().next());
                assertEquals(newGuideId, getNewGuideId(statement));
                assertEquals(preservedRows, getPreservedRows(statement, "templates", newGuideId));
                assertTrue(statement.executeQuery("""
                        SELECT 1 FROM documents d JOIN templates t USING (template_id, owner_id, document_type)
                        JOIN document_sources ds USING (document_id, owner_id)
                        JOIN sources s USING (source_id, owner_id)
                        JOIN attachments a USING (source_id)
                        JOIN document_assets da USING (document_id, owner_id)
                        WHERE t.title = 'keep' AND d.title = 'saved' AND s.name = '개인 작성 지침'
                            AND (SELECT count(*) FROM withdrawal_cleanup) = 1
                            AND (SELECT count(*) FROM upload_attempts) = 1
                            AND isolation_audit.marker_intact()
                        """).next());
                for (String relation : new String[]{"guids", "guid_versions", "portfolio_references", "generation_jobs",
                        "writing_preferences", "generation_event_seq", "templates_v2", "migration_259_images", "migration_259_guides"}) {
                    assertTrue(statement.executeQuery("SELECT 1 WHERE to_regclass('" + relation + "') IS NULL").next());
                }
                statement.execute("DELETE FROM templates");
                assertTrue(statement.executeQuery("SELECT 1 FROM documents WHERE template_id IS NULL").next());
            } finally {
                connection.rollback();
            }
        }
    }

    private static String getPreservedRows(Statement statement, String templateTable, long newGuideId) throws SQLException {
        StringBuilder rows = new StringBuilder();
        for (String table : new String[]{templateTable, "documents", "document_sources", "document_assets",
                "document_image_cleanup", "sources", "attachments", "upload_attempts", "withdrawal_cleanup",
                "catchup_users", "catchup_social_accounts", "catchup_sessions", "withdrawal_proofs", "account_merge_history"}) {
            try (ResultSet result = statement.executeQuery("SELECT jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)) FROM "
                    + table + " t" + ("sources".equals(table) ? " WHERE source_id <> " + newGuideId : ""))) {
                assertTrue(result.next());
                rows.append(result.getString(1)).append('\n');
            }
        }
        return rows.toString();
    }

    private static void assertMigrationGuards(Connection connection, Statement statement,
            String migration, String templateTable) throws SQLException {
        for (String target : new String[]{"guid-images/1/00000000-0000-0000-0000-000000000004.png",
                "legacy/unknown.png"}) {
            assertBlocked(connection, statement, migration, templateTable,
                    "INSERT INTO withdrawal_cleanup SELECT owner_id, '" + target + "' FROM documents",
                    "unresolved legacy withdrawal cleanup");
        }
        assertBlocked(connection, statement, migration, templateTable, """
                UPDATE upload_attempts SET object_keys = object_keys || chr(10) ||
                    'guid-images/1/00000000-0000-0000-0000-000000000003.png' || chr(10) || 'other'
                """, "unresolved legacy upload attempts");
        String dropKey = """
                DO $$
                DECLARE key_name name;
                BEGIN
                    SELECT conname INTO STRICT key_name FROM pg_constraint
                        WHERE conrelid = 'documents'::regclass AND confrelid = '%s'::regclass AND contype = 'f';
                    EXECUTE format('ALTER TABLE documents DROP CONSTRAINT %%I', key_name);
                END $$;
                """.formatted(templateTable);
        String simpleKey = "ALTER TABLE documents ADD FOREIGN KEY (template_id) REFERENCES " + templateTable
                + "(template_id) ON DELETE SET NULL (template_id)";
        String compositeKey = "ALTER TABLE documents ADD FOREIGN KEY (template_id, owner_id, document_type) REFERENCES "
                + templateTable + "(template_id, owner_id, document_type) ON DELETE ";
        for (String setup : new String[]{dropKey, dropKey + simpleKey, dropKey + compositeKey + "CASCADE",
                dropKey + compositeKey + "SET NULL", dropKey + compositeKey + "SET NULL (template_id) NOT VALID",
                compositeKey + "CASCADE"}) {
            assertBlocked(connection, statement, migration, templateTable, setup, "Invalid documents template foreign key");
        }
    }

    private static void assertBlocked(Connection connection, Statement statement, String migration,
            String templateTable, String setup, String expectedError) throws SQLException {
        Savepoint clean = connection.setSavepoint();
        statement.execute(setup);
        String original = getPreservedRows(statement, templateTable, 0);
        Savepoint pending = connection.setSavepoint();
        SQLException failure = assertThrows(SQLException.class, () -> statement.execute(migration));
        assertTrue(failure.getMessage().contains(expectedError), failure.getMessage());
        connection.rollback(pending);
        assertEquals(original, getPreservedRows(statement, templateTable, 0));
        if ("templates_v2".equals(templateTable)) {
            assertTrue(statement.executeQuery("SELECT 1 FROM writing_preferences HAVING count(*) = 4").next());
            assertTrue(statement.executeQuery("SELECT 1 FROM guids HAVING count(*) = 2").next());
        }
        connection.rollback(clean);
    }

    private static void assertPreferenceFailure(Connection connection, Statement statement, String migration,
            String setup, String expectedError) throws SQLException {
        Savepoint clean = connection.setSavepoint();
        statement.execute(setup);
        Savepoint invalid = connection.setSavepoint();
        SQLException failure = assertThrows(SQLException.class, () -> statement.execute(migration));
        assertTrue(failure.getMessage().contains(expectedError), failure.getMessage());
        connection.rollback(invalid);
        assertTrue(statement.executeQuery("SELECT 1 FROM writing_preferences HAVING count(*) = 4").next());
        assertTrue(statement.executeQuery("SELECT 1 FROM sources HAVING count(*) = 4").next());
        connection.rollback(clean);
    }

    private static long getNewGuideId(Statement statement) throws SQLException {
        try (ResultSet rows = statement.executeQuery("""
                SELECT s.source_id FROM sources s JOIN documents d USING (owner_id)
                WHERE s.source_type = 'GUIDE' AND s.name = '개인 작성 지침'
                    AND s.details ->> 'content' = E'문체 · 간결\\n디자인 · 단색\\n작성 방향 · 구체적\\n제외 표현 · 과장'
                """)) {
            assertTrue(rows.next());
            long sourceId = rows.getLong(1);
            assertFalse(rows.next());
            return sourceId;
        }
    }

    private static void insertWritingPreferences(Statement statement) throws SQLException {
        statement.execute("""
                INSERT INTO sources(owner_id,source_type,name,details)
                    SELECT owner_id,'REFERENCE','원본','{"content":"예문 guid-images/1/00000000-0000-0000-0000-000000000004.png"}' FROM documents;
                INSERT INTO sources(owner_id,source_type,name,details)
                    SELECT owner_id,'TARGET_COMPANY','회사','{"content":"회사 정보"}' FROM documents;
                INSERT INTO catchup_users(user_id) SELECT lpad(i::text,32,'0')::uuid FROM generate_series(1,3) i;
                INSERT INTO sources(owner_id,source_type,name,details)
                    VALUES (lpad('1',32,'0')::uuid,'GUIDE','수동 가져오기',
                        '{"content":"문체 · 간결\\n디자인 · 단색\\n작성 방향 · 구체적\\n제외 표현 · 과장"}');
                INSERT INTO writing_preferences(user_id,revision,instructions,templates,favorites)
                    SELECT user_id, gen_random_uuid(),
                        CASE WHEN user_id = lpad('2',32,'0')::uuid THEN '{}'::jsonb
                             WHEN user_id = lpad('3',32,'0')::uuid THEN '{"tone":"  \\t","rules":null,"design":""}'::jsonb
                             ELSE '{"rules":" 구체적 ","tone":"\\uFEFF간결\\t","exclusions":" 과장\\n",
                                    "design":"\\u3000단색\\u00a0"}'::jsonb END,
                        '{"RESUME":1}', '{"2":"reference"}'
                    FROM catchup_users
                """);
    }

    private static void createLegacyTables(Statement statement) throws SQLException {
        statement.execute("""
                ALTER TABLE templates RENAME TO templates_v2;
                ALTER SEQUENCE templates_template_id_seq RENAME TO templates_v2_template_id_seq;
                CREATE TABLE templates (title text);
                CREATE TABLE guids (guid_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                    owner_id uuid, guid_type text, title text, status text, content jsonb);
                CREATE TABLE guid_versions (version_id bigint GENERATED ALWAYS AS IDENTITY,
                    guid_id bigint REFERENCES guids, title text, reason text, document_updated_at timestamptz, content jsonb);
                CREATE TABLE generation_jobs (status text);
                CREATE TABLE portfolio_references (guid_id bigint REFERENCES guids);
                CREATE TABLE writing_preferences (user_id uuid PRIMARY KEY REFERENCES catchup_users(user_id),
                    revision uuid NOT NULL, instructions jsonb NOT NULL, templates jsonb NOT NULL, favorites jsonb NOT NULL);
                CREATE SEQUENCE generation_event_seq
                """);
    }

    private static void insertFixtures(Statement statement) throws SQLException {
        statement.execute("""
                INSERT INTO catchup_users(user_id) VALUES (gen_random_uuid());
                INSERT INTO sources(owner_id, source_type, name, details)
                    SELECT user_id,'GUIDE','개인 작성 지침','{"content":"기존 본문"}' FROM catchup_users;
                INSERT INTO templates_v2(owner_id, title, document_type, content)
                    SELECT user_id,'keep','RESUME','{"schemaVersion":1,"pages":[]}' FROM catchup_users;
                INSERT INTO documents(owner_id, title, document_type, template_id, content)
                    SELECT owner_id,'saved',document_type,template_id,
                        content || '{"note":"guid-images/1/00000000-0000-0000-0000-000000000003.png"}'::jsonb
                    FROM templates_v2;
                INSERT INTO document_sources(document_id, source_id, owner_id, source_type, sort_order)
                    SELECT 1,1,user_id,'GUIDE',0 FROM catchup_users;
                INSERT INTO guids(owner_id, guid_type, title, status, content)
                    SELECT user_id,'RESUME','old','DRAFT',jsonb_build_object('images',
                        (SELECT jsonb_agg(jsonb_build_object('imageId', lpad(i::text,32,'0')::uuid))
                         FROM generate_series(1,5) i)) FROM catchup_users;
                INSERT INTO guid_versions(guid_id,title,reason,document_updated_at,content)
                    VALUES (1,'old','INITIAL',now(),'{"images":[{"imageId":"00000000-0000-0000-0000-000000000001"},
                        {"imageId":"00000000-0000-0000-0000-000000000006"},{"imageId":"bad"}]}');
                INSERT INTO guids(guid_type,title,status,content)
                    VALUES ('RESUME','unknown','DRAFT','{"images":[{"imageId":"00000000-0000-0000-0000-000000000001"}]}');
                INSERT INTO attachments(attachment_id,source_id,original_name,content_type,size_bytes,object_key)
                    VALUES (gen_random_uuid(),1,'a','image/png',1,'guid-images/1/00000000-0000-0000-0000-000000000002.png');
                INSERT INTO upload_attempts(request_id,object_keys)
                    VALUES (gen_random_uuid(),'00000000-0000-0000-0000-000000000003');
                INSERT INTO withdrawal_cleanup SELECT user_id,'00000000-0000-0000-0000-000000000004'
                    FROM catchup_users;
                INSERT INTO document_image_cleanup VALUES
                    ('document-images/1/00000000-0000-0000-0000-000000000001','legacy_jobs','test','test');
                INSERT INTO document_assets(asset_id,document_id,owner_id,object_key,file_name,content_type,size_bytes)
                    SELECT gen_random_uuid(),1,user_id,'guid-images/1/00000000-0000-0000-0000-000000000005.png',
                        'a','image/png',1 FROM catchup_users
                """);
    }
}
