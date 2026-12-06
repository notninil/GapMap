package com.csit321g1.thebackburners.gapmap;

import static org.junit.jupiter.api.Assertions.*;
import com.csit321g1.thebackburners.gapmap.entity.ConfidenceLevel;
import com.csit321g1.thebackburners.gapmap.entity.Difficulty;
import com.csit321g1.thebackburners.gapmap.entity.GapType;
import com.csit321g1.thebackburners.gapmap.entity.MasteryLevel;
import com.csit321g1.thebackburners.gapmap.entity.MaterialType;
import com.csit321g1.thebackburners.gapmap.entity.Role;
import com.csit321g1.thebackburners.gapmap.entity.Status;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Reuses the standard workflow tests against migrated PostgreSQL with a restricted login. */
@Testcontainers
@ActiveProfiles("supabase")
@AutoConfigureMockMvc
@SpringBootTest(properties = {
    "spring.flyway.enabled=true",
    "spring.flyway.url=${SUPABASE_DB_URL}",
    "spring.flyway.user=${SUPABASE_MIGRATION_USER}",
    "spring.flyway.password=${SUPABASE_MIGRATION_PASSWORD}",
    "spring.jpa.hibernate.ddl-auto=validate", "app.seed=true",
    "app.seed-password=GapMap123!", "app.cookie-secure=false"
})
class PostgreSqlWorkflowTest extends WorkflowIntegrationTest {
  @Container
  static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine")
      .withDatabaseName("gapmap_ci")
      .withInitScript("postgres-bootstrap.sql");

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry r) {
    // Local disposable container has no TLS. Production profile still requires verified TLS.
    r.add("SUPABASE_DB_URL", () -> postgres.getJdbcUrl() + "?sslmode=verify-full");
    r.add("SUPABASE_DB_USER", () -> "gapmap_test_app");
    r.add("SUPABASE_DB_PASSWORD", () -> "runtime-test-only");
    r.add("SUPABASE_MIGRATION_USER", () -> "gapmap_test_migrator");
    r.add("SUPABASE_MIGRATION_PASSWORD", () -> "migration-test-only");
    r.add("JWT_SECRET", () -> "integration-test-secret-32-characters-minimum");
    r.add("TEACHER_INVITE_CODE", () -> "TEST-TEACHER");
    r.add("FRONTEND_ORIGIN", () -> TEST_ORIGIN);
    r.add("spring.datasource.url", postgres::getJdbcUrl);
    r.add("spring.flyway.url", postgres::getJdbcUrl);
  }

  @Test void migrationsCoverAllTablesAndRuntimeCannotCreateOrReadHistory() throws Exception {
    try (var c = DriverManager.getConnection(postgres.getJdbcUrl(), "gapmap_test_migrator", "migration-test-only");
         var s = c.createStatement();
         var rows = s.executeQuery("select version from gapmap.flyway_schema_history where success order by installed_rank")) {
      var versions = new ArrayList<String>();
      while (rows.next()) versions.add(rows.getString(1));
      assertEquals(List.of("1", "2", "3", "4"), versions);
    }
    try (var c = DriverManager.getConnection(postgres.getJdbcUrl(), "gapmap_test_app", "runtime-test-only");
         var s = c.createStatement()) {
      try (var rows = s.executeQuery("select count(*) from information_schema.tables where table_schema='gapmap'")) {
        assertTrue(rows.next());
        // Migration history is intentionally invisible to the runtime role.
        assertEquals(15, rows.getInt(1));
      }
      try (var rows = s.executeQuery("""
          select count(*) as identity_count,
                 bool_and(sequence_name is not null and has_sequence_privilege(sequence_name, 'USAGE')
                     and has_sequence_privilege(sequence_name, 'SELECT')
                     and not has_sequence_privilege(sequence_name, 'UPDATE')) as expected_grants
          from (
            select pg_get_serial_sequence(format('%I.%I', table_schema, table_name), column_name) as sequence_name
            from information_schema.columns where table_schema = 'gapmap' and is_identity = 'YES'
          ) identities
          """)) {
        assertTrue(rows.next());
        assertEquals(13, rows.getInt("identity_count"));
        assertTrue(rows.getBoolean("expected_grants"));
      }
      try (var rows = s.executeQuery("""
          select rolsuper or rolcreaterole or rolcreatedb or rolreplication or rolbypassrls
              or has_schema_privilege('gapmap', 'CREATE')
              or has_database_privilege(current_database(), 'TEMPORARY')
              or pg_has_role('gapmap_test_migrator', 'MEMBER')
          from pg_roles where rolname = current_user
          """)) {
        assertTrue(rows.next());
        assertFalse(rows.getBoolean(1));
      }
      assertThrows(java.sql.SQLException.class,
          () -> s.execute("create table gapmap.forbidden(id bigint)"));
      assertThrows(java.sql.SQLException.class,
          () -> s.executeQuery("select * from gapmap.flyway_schema_history"));
      assertPersistedEnumConstraints(s);
    }
  }

  private static void assertPersistedEnumConstraints(Statement statement) throws SQLException {
    var expectedTypes = Map.of(
        "ck_users_role", Role.class,
        "ck_gap_type", GapType.class,
        "ck_gap_status", Status.class,
        "ck_material_type", MaterialType.class,
        "ck_question_difficulty", Difficulty.class,
        "ck_recommendation_status", Status.class,
        "ck_response_confidence", ConfidenceLevel.class,
        "ck_result_mastery", MasteryLevel.class);
    var labels = Pattern.compile("'([A-Z_]+)'");
    var actual = new HashMap<String, Set<String>>();
    try (var rows = statement.executeQuery("""
        select conname, pg_get_constraintdef(oid)
        from pg_constraint where connamespace = 'gapmap'::regnamespace and contype = 'c'
        """)) {
      while (rows.next()) {
        String name = rows.getString(1);
        if (expectedTypes.containsKey(name)) {
          actual.put(name, labels.matcher(rows.getString(2)).results()
              .map(match -> match.group(1)).collect(Collectors.toSet()));
        }
      }
    }
    assertEquals(expectedTypes.keySet(), actual.keySet());
    expectedTypes.forEach((name, type) -> assertEquals(
        Stream.of(type.getEnumConstants()).map(Enum::name).collect(Collectors.toSet()),
        actual.get(name), name));
  }
}
