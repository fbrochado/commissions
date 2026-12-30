package demo.reports.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import demo.reports.support.ApiTest;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** createDeal's idempotencyKey: trying again after a timeout must not book the deal twice. */
class DealKeysTest extends ApiTest {
  private static final String SPLITS = "rep-a 60.00, rep-b 40.00";

  @Autowired
  private JdbcClient jdbc;
  @Autowired
  private PlatformTransactionManager transactions;

  @BeforeEach
  void start() {
    reset("empty");
  }

  @Test
  void theSameKeyBooksOneDeal() {
    JsonNode first = ok(book("k"));
    calculate("2026-Q1");
    assertThat(ok(book("k"))).isEqualTo(first);
    assertBookedOnce();
    // The repeat changed nothing, so the calculation still counts.
    ok(close("2026-Q1"));
  }

  @Test
  void spacesAndTheOrderOfRepsAreNotOtherValues() {
    String id = id(ok(book("k")));
    assertThat(id(ok(createDealWithKey("k", " Acme ", "100.00", "2026-01-10", "rep-b 40.00, rep-a 60.00")))).isEqualTo(id);
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "Other | 100.00 | 2026-01-10 | rep-a 60.00, rep-b 40.00",
      "acme | 100.00 | 2026-01-10 | rep-a 60.00, rep-b 40.00",
      "Acme | 100.01 | 2026-01-10 | rep-a 60.00, rep-b 40.00",
      "Acme | 100.00 | 2026-01-11 | rep-a 60.00, rep-b 40.00",
      "Acme | 100.00 | 2026-01-10 | rep-a 40.00, rep-b 60.00",
      "Acme | 100.00 | 2026-01-10 | rep-a 60.00, rep-c 40.00",
      "Acme | 100.00 | 2026-01-10 | rep-a 100.00",
      // Refused for the key even when the new values are wrong themselves.
      "Acme | 0.00 | 2026-01-10 | rep-a 60.00, rep-b 40.00"})
  void otherValuesAreRefused(String customer, String amount, String closedOn, String splits) {
    ok(book("k"));
    refusedKey(createDealWithKey("k", customer, amount, closedOn, splits));
    assertBookedOnce();
  }

  @Test
  void aCancelledDealIsStillTheAnswer() {
    String id = id(ok(book("k")));
    ok(cancel(id));
    JsonNode again = ok(book("k")).path("deal");
    assertThat(again.path("id").asString()).isEqualTo(id);
    assertThat(again.path("status").asString()).isEqualTo("CANCELLED");
    assertBookedOnce();
  }

  @Test
  void aDealOfAPeriodClosedSinceIsStillTheAnswer() {
    String id = id(ok(book("k")));
    calculate("2026-Q1");
    ok(close("2026-Q1"));
    assertThat(id(ok(book("k")))).isEqualTo(id);
    assertThat(code(book("another"))).isEqualTo("PERIOD_CLOSED");
    assertBookedOnce();
  }

  @Test
  void aRefusedDealLeavesTheKeyFree() {
    assertThat(code(createDealWithKey("k", "Acme", "100.00", "2026-01-10", "rep-a 60.00, rep-x 40.00"))).isEqualTo("NOT_FOUND");
    assertThat(code(createDealWithKey("k", "Acme", "0.00", "2026-01-10", SPLITS))).isEqualTo("VALIDATION");
    ok(book("k"));
    assertBookedOnce();
  }

  @Test
  void withoutAKeyEveryCallBooksADeal() {
    assertThat(id(ok(createDeal("5.00", "2026-01-10", SPLITS)))).isNotEqualTo(id(ok(createDeal("5.00", "2026-01-10", SPLITS))));
    assertThat(id(ok(book("k1")))).isNotEqualTo(id(ok(book("k2"))));
    assertThat(count("deal")).isEqualTo(4);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 101})
  void aKeyHasOneToOneHundredCharacters(int length) {
    refusedKey(book("k".repeat(length)));
    ok(book("k".repeat(100)));
  }

  @Test
  void aBlankKeyIsRefused() {
    refusedKey(book("  "));
    assertThat(count("deal")).isZero();
  }

  @Test
  void manyCallsAtOnceBookOneDeal() throws Exception {
    Callable<String> call = () -> id(ok(book("shared")));
    Set<String> ids = new HashSet<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
      for (Future<String> id : pool.invokeAll(Collections.nCopies(8, call))) ids.add(id.get());
    }
    assertThat(ids).hasSize(1);
    assertBookedOnce();
  }

  @Test
  void aRepeatWaitsForTheFirstCall() throws Exception {
    assertThat(whileTheFirstCallRuns(true)).isEqualTo(jdbc.sql("SELECT id FROM deal").query(String.class).single());
    assertBookedOnce();
  }

  @Test
  void aRepeatBooksTheDealWhenTheFirstCallFails() throws Exception {
    assertThat(whileTheFirstCallRuns(false)).isEqualTo(jdbc.sql("SELECT id FROM deal").query(String.class).single());
    assertBookedOnce();
  }

  @Test
  void theDatabaseItselfRefusesASecondDeal() {
    ok(book("k"));
    assertThatThrownBy(() -> jdbc.sql("""
        INSERT INTO deal (id, customer, amount_cents, closed_on, period_id, idempotency_key) VALUES ('x', 'x', 1, '2026-01-10', '2026-Q1', 'k')
        """).update()).hasStackTraceContaining("deal_idempotency_key");
  }

  @Test
  void resetClearsTheKeys() {
    String before = id(ok(book("k")));
    reset("empty");
    assertThat(id(ok(createDealWithKey("k", "Other", "7.00", "2026-01-10", "rep-c 100.00")))).isNotEqualTo(before);
    assertBookedOnce();
  }

  /** Books in an open transaction, repeats the call meanwhile, then commits or rolls back. Returns the repeat's deal id. */
  private String whileTheFirstCallRuns(boolean commit) throws Exception {
    try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
      Future<String> repeat = new TransactionTemplate(transactions).execute(status -> {
        // By hand, so nothing but the key and the lock connects the two calls.
        jdbc.sql("SELECT id FROM period ORDER BY starts_on FOR NO KEY UPDATE").query(String.class).list();
        jdbc.sql("""
            INSERT INTO deal (id, customer, amount_cents, closed_on, period_id, idempotency_key) VALUES ('deal-first', 'Acme', 10000, '2026-01-10', '2026-Q1', 'k');
            INSERT INTO deal_split (deal_id, rep_id, share_bp, credit_cents) VALUES ('deal-first', 'rep-a', 6000, 6000), ('deal-first', 'rep-b', 4000, 4000);
            INSERT INTO outbox (event_id, type, payload, created_at) VALUES ('event-first', 'DEAL_CREATED', '{"subjectId": "deal-first", "periodId": "2026-Q1"}', now());
            """).update();
        Future<String> call = pool.submit(() -> id(ok(book("k"))));
        waitForALock();
        assertThat(call.isDone()).isFalse();
        if (!commit) status.setRollbackOnly();
        return call;
      });
      return repeat.get(20, TimeUnit.SECONDS);
    }
  }

  private void waitForALock() {
    long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
    while (jdbc.sql("SELECT count(*) FROM pg_locks WHERE NOT granted").query(Integer.class).single() == 0) {
      if (System.nanoTime() > deadline) throw new AssertionError("The repeated call never waited");
      Thread.onSpinWait();
    }
  }

  private JsonNode book(String key) {
    return createDealWithKey(key, "Acme", "100.00", "2026-01-10", SPLITS);
  }

  private void assertBookedOnce() {
    assertThat(count("deal")).isEqualTo(1);
    assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE type = 'DEAL_CREATED'").query(Integer.class).single()).isEqualTo(1);
  }

  private int count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
  }

  private static String id(JsonNode payload) {
    return payload.path("deal").path("id").asString();
  }

  private static void refusedKey(JsonNode payload) {
    assertThat(code(payload)).isEqualTo("VALIDATION");
    assertThat(payload.path("errors").path(0).path("field").asString()).isEqualTo("idempotencyKey");
    assertThat(payload.path("deal").isNull()).isTrue();
  }
}
