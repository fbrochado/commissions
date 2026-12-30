package demo.reports.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import demo.reports.support.ApiTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Staging and production hold data written under V1, and a failed deployment goes back to the version before. */
class MigrationTest extends ApiTest {
  private static final String SCHEMA = "migration_test";
  private static final String OLD_INSERT = "INSERT INTO deal (id, customer, amount_cents, closed_on, period_id) VALUES (:id, 'Acme', 100, '2026-01-10', 'p1')";

  @Value("${spring.datasource.url}")
  private String url;
  @Value("${spring.datasource.username}")
  private String user;
  @Value("${spring.datasource.password}")
  private String password;
  // Not from the app's pool: a schema set there would stay for the next test.
  private SingleConnectionDataSource database;
  private JdbcClient jdbc;

  @BeforeEach
  void aDatabaseFilledUnderV1() throws Exception {
    flyway("1").clean();
    flyway("1").migrate();
    database = new SingleConnectionDataSource(url, user, password, true);
    database.getConnection().setSchema(SCHEMA);
    jdbc = JdbcClient.create(database);
    jdbc.sql("""
        INSERT INTO rep VALUES ('rep-a', 'Alice', 'a@example.test');
        INSERT INTO period (id, name, starts_on, ends_on, changed_at) VALUES ('p1', 'P1', '2026-01-01', '2026-03-31', now());
        """).update();
    for (String id : new String[] {"old-1", "old-2"}) jdbc.sql(OLD_INSERT).param("id", id).update();
    jdbc.sql("INSERT INTO deal_split SELECT id, 'rep-a', 10000, 100 FROM deal").update();
  }

  @AfterEach
  void cleanUp() {
    database.destroy();
    flyway("latest").clean();
  }

  @Test
  void keepsTheDealsAndAddsUniqueKeys() {
    assertThat(flyway("latest").migrate().migrationsExecuted).isPositive();
    assertThat(jdbc.sql("SELECT id || ' ' || amount_cents || ' ' || coalesce(idempotency_key, 'none') FROM deal ORDER BY id").query(String.class).list())
        .containsExactly("old-1 100 none", "old-2 100 none");
    assertThat(jdbc.sql("SELECT count(*) FROM deal_split").query(Integer.class).single()).isEqualTo(2);
    jdbc.sql("UPDATE deal SET idempotency_key = 'k' WHERE id = 'old-1'").update();
    assertThatThrownBy(() -> jdbc.sql("UPDATE deal SET idempotency_key = 'k' WHERE id = 'old-2'").update()).hasStackTraceContaining("deal_idempotency_key");
  }

  @Test
  void theVersionBeforeStillWorksOnIt() {
    flyway("latest").migrate();
    // It knows V1 only; Flyway has to accept the newer migration it finds.
    assertThat(flyway("1").migrate().migrationsExecuted).isZero();
    jdbc.sql(OLD_INSERT).param("id", "old-3").update();
    // Its test reset, word for word.
    jdbc.sql("""
        TRUNCATE rep, plan, plan_version, tier, plan_assignment, period, quota, deal, deal_split, calculation_run,
          ledger_entry, payout, report_job, outbox RESTART IDENTITY
        """).update();
    assertThat(jdbc.sql("SELECT count(*) FROM deal").query(Integer.class).single()).isZero();
  }

  private Flyway flyway(String target) {
    return Flyway.configure().dataSource(url, user, password).schemas(SCHEMA).locations("classpath:db/migration").target(target).cleanDisabled(false).load();
  }
}
