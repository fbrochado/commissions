package demo.reports.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import demo.reports.support.ApiTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Payouts read "commission clawbacks carriedIn payable carriedOut". */
class CommissionFlowTest extends ApiTest {
  private static final String Q1_A = "22500.00 0.00 0.00 22500.00 0.00";

  @Autowired
  private JdbcClient jdbc;

  @BeforeEach
  void start() {
    reset("default");
  }

  @Test
  void calculatesTheFirstQuarter() {
    JsonNode run = calculate("2026-Q1");
    JsonNode payouts = run.path("payouts");
    assertThat(payouts.size()).isEqualTo(3);
    assertThat(payout(payouts, "rep-a")).isEqualTo(Q1_A);
    assertThat(payout(payouts, "rep-b")).isEqualTo("2400.00 0.00 0.00 2400.00 0.00");
    assertThat(payout(payouts, "rep-c")).isEqualTo("36000.00 0.00 0.00 36000.00 0.00");
    assertThat(payouts.path(0).path("credited").asString()).isEqualTo("300000.00");
    assertThat(payouts.path(0).path("attainment").asString()).isEqualTo("120.00");
    assertThat(payouts.path(1).path("attainment").asString()).isEqualTo("16.00");
    assertThat(run.path("createdAt").asString()).isEqualTo("2026-04-05T12:00:00Z");
    List<String> lines = new ArrayList<>();
    gql("{ ledger(periodId: \"2026-Q1\", repId: \"rep-a\") { type amount deal { id } } }")
        .forEach(it -> lines.add(it.path("deal").path("id").asString() + " " + it.path("amount").asString()));
    assertThat(lines).containsExactly("deal-1 10800.00", "deal-2 1200.00", "deal-2 3600.00", "deal-3 900.00", "deal-3 6000.00");
  }

  @Test
  void cancellingInAClosedPeriodClawsBackTheDifference() {
    calculate("2026-Q1");
    ok(close("2026-Q1"));
    JsonNode ledgerBefore = gql("{ ledger(periodId: \"2026-Q1\") { id amount createdAt } }");
    ok(cancel("deal-2"));
    JsonNode q2 = calculate("2026-Q2").path("payouts");
    assertThat(payout(q2, "rep-a")).isEqualTo("0.00 -6900.00 0.00 0.00 -6900.00");
    assertThat(payout(q2, "rep-b")).isEqualTo("0.00 -2400.00 0.00 0.00 -2400.00");
    assertThat(payout(q2, "rep-c")).isEqualTo("0.00 0.00 0.00 0.00 0.00");
    assertThat(payout(payouts("2026-Q1"), "rep-a")).isEqualTo(Q1_A);
    assertThat(gql("{ ledger(periodId: \"2026-Q1\") { id amount createdAt } }")).isEqualTo(ledgerBefore);

    ok(createDeal("100000.00", "2026-04-10", "rep-a 100.00"));
    assertThat(payout(calculate("2026-Q2").path("payouts"), "rep-a")).isEqualTo("6000.00 -6900.00 0.00 0.00 -900.00");
    ok(close("2026-Q2"));
    assertThat(payout(calculate("2026-Q3").path("payouts"), "rep-a")).isEqualTo("0.00 0.00 -900.00 0.00 -900.00");
  }

  @Test
  void severalCancelledDealsOfOneClosedPeriodAreNeverClawedBackTwice() {
    reset("closed");
    ok(cancel("deal-2"));
    ok(cancel("deal-1"));
    ok(cancel("deal-3"));
    assertThat(clawbacks("2026-Q2")).containsExactly("rep-a deal-2 -6900.00", "rep-b deal-2 -2400.00", "rep-a deal-1 -12000.00", "rep-a deal-3 -3600.00");
    assertThat(payout(calculate("2026-Q2").path("payouts"), "rep-a")).isEqualTo("0.00 -22500.00 0.00 0.00 -22500.00");
    assertThat(code(cancel("deal-1"))).isEqualTo("ALREADY_CANCELLED");
  }

  @Test
  void aClawbackSkipsPeriodsThatAreAlreadyClosed() {
    reset("closed");
    ok(cancel("deal-2"));
    calculate("2026-Q2");
    ok(close("2026-Q2"));
    ok(cancel("deal-1"));
    // The second one still counts the clawback posted in Q2.
    assertThat(clawbacks("2026-Q2")).containsExactly("rep-a deal-2 -6900.00", "rep-b deal-2 -2400.00");
    assertThat(clawbacks("2026-Q3")).containsExactly("rep-a deal-1 -12000.00");
  }

  @Test
  void withoutAnOpenPeriodNothingIsCancelled() {
    reset("closed");
    for (String period : List.of("2026-Q2", "2026-Q3")) {
      calculate(period);
      ok(close(period));
    }
    assertThat(code(cancel("deal-2"))).isEqualTo("PERIOD_CLOSED");
    assertThat(gql("{ deal(id: \"deal-2\") { status } }").path("status").asString()).isEqualTo("BOOKED");
  }

  @Test
  void clawbacksKeepThePlanVersionThePeriodClosedWith() {
    reset("closed");
    jdbc.sql("INSERT INTO plan_version (id, plan_id, mode, effective_from) VALUES ('plan-standard-v2', 'plan-standard', 'MARGINAL', '2026-01-02')").update();
    jdbc.sql("INSERT INTO tier (plan_version_id, position, rate_bp) VALUES ('plan-standard-v2', 1, 5000)").update();
    ok(cancel("deal-2"));
    assertThat(clawbacks("2026-Q2")).containsExactly("rep-a deal-2 -6900.00", "rep-b deal-2 -2400.00");
  }

  @Test
  void cancellingInAnOpenPeriodOnlyMarksTheDeal() {
    calculate("2026-Q1");
    ok(cancel("deal-2"));
    assertThat(clawbacks("2026-Q2")).isEmpty();
    assertThat(payout(payouts("2026-Q1"), "rep-a")).isEqualTo(Q1_A);
    assertThat(code(close("2026-Q1"))).isEqualTo("NOT_CALCULATED");
    assertThat(payout(calculate("2026-Q1").path("payouts"), "rep-a")).isEqualTo("15600.00 0.00 0.00 15600.00 0.00");
    ok(close("2026-Q1"));
    assertThat(code(cancel("deal-2"))).isEqualTo("ALREADY_CANCELLED");
  }

  @Test
  void closingNeedsAFreshRunAndTheEarlierPeriods() {
    assertThat(code(close("2026-Q1"))).isEqualTo("NOT_CALCULATED");
    calculate("2026-Q2");
    assertThat(code(close("2026-Q2"))).isEqualTo("PERIOD_ORDER");
    calculate("2026-Q1");
    ok(createDeal("10.00", "2026-01-05", "rep-b 100.00"));
    assertThat(code(close("2026-Q1"))).isEqualTo("NOT_CALCULATED");
    calculate("2026-Q1");
    ok(adjust("2026-Q1", "5.00"));
    assertThat(code(close("2026-Q1"))).isEqualTo("NOT_CALCULATED");
    calculate("2026-Q1");
    JsonNode closed = ok(close("2026-Q1")).path("period");
    assertThat(closed.path("status").asString()).isEqualTo("CLOSED");
    assertThat(closed.path("closedAt").asString()).isEqualTo("2026-04-05T12:00:00Z");
    assertThat(code(close("2026-Q1"))).isEqualTo("PERIOD_CLOSED");
  }

  @Test
  void aClosedPeriodAcceptsNoChanges() {
    reset("closed");
    assertThat(code(createDeal("10.00", "2026-03-31", "rep-a 100.00"))).isEqualTo("PERIOD_CLOSED");
    assertThat(code(adjust("2026-Q1", "5.00"))).isEqualTo("PERIOD_CLOSED");
    assertThat(code(gql("mutation { calculatePeriod(periodId: \"2026-Q1\") { run { id } errors { code } } }"))).isEqualTo("PERIOD_CLOSED");
  }

  @Test
  void aNewCarryOverMakesTheNextPeriodsRunStale() {
    ok(adjust("2026-Q1", "-30000.00"));
    calculate("2026-Q1");
    assertThat(payout(calculate("2026-Q2").path("payouts"), "rep-a")).isEqualTo("0.00 0.00 -7500.00 0.00 -7500.00");
    ok(adjust("2026-Q1", "-100.00"));
    calculate("2026-Q1");
    ok(close("2026-Q1"));
    assertThat(code(close("2026-Q2"))).isEqualTo("NOT_CALCULATED");
    assertThat(payout(calculate("2026-Q2").path("payouts"), "rep-a")).isEqualTo("0.00 0.00 -7600.00 0.00 -7600.00");
    ok(close("2026-Q2"));
  }

  @Test
  void theOrderOfEventsSurvivesAClockSetBack() {
    calculate("2026-Q1");
    testRoute("PUT", "/clock", "{\"now\":\"2026-01-01T00:00:00Z\"}");
    ok(adjust("2026-Q1", "100.00"));
    assertThat(code(close("2026-Q1"))).isEqualTo("NOT_CALCULATED");
    assertThat(payout(calculate("2026-Q1").path("payouts"), "rep-a")).endsWith("22600.00 0.00");
    ok(close("2026-Q1"));
  }

  @Test
  void recalculatingKeepsTheOldEntries() {
    calculate("2026-Q1");
    int entries = gql("{ ledger(periodId: \"2026-Q1\") { id } }").size();
    calculate("2026-Q1");
    assertThat(gql("{ ledger(periodId: \"2026-Q1\") { id } }").size()).isEqualTo(entries * 2);
    assertThat(payout(payouts("2026-Q1"), "rep-a")).isEqualTo(Q1_A);
  }

  @Test
  void theLedgerRefusesUpdatesAndDeletes() {
    calculate("2026-Q1");
    assertThatThrownBy(() -> jdbc.sql("UPDATE ledger_entry SET amount_cents = 0").update()).hasStackTraceContaining("append-only");
    assertThatThrownBy(() -> jdbc.sql("DELETE FROM ledger_entry").update()).hasStackTraceContaining("append-only");
  }

  @Test
  void everyChangeWritesItsEvent() {
    calculate("2026-Q1");
    ok(close("2026-Q1"));
    ok(cancel("deal-2"));
    ok(adjust("2026-Q2", "1.00"));
    assertThat(jdbc.sql("SELECT type || ' ' || (payload->>'periodId') FROM outbox ORDER BY id").query(String.class).list()).containsExactly(
        "DEAL_CREATED 2026-Q1", "DEAL_CREATED 2026-Q1", "DEAL_CREATED 2026-Q1", "DEAL_CREATED 2026-Q1", "PERIOD_CALCULATED 2026-Q1",
        "PERIOD_CLOSED 2026-Q1", "DEAL_CANCELLED 2026-Q1", "CLAWBACK_POSTED 2026-Q2", "CLAWBACK_POSTED 2026-Q2", "ADJUSTMENT_ADDED 2026-Q2");
  }

  @Test
  void aRefusedChangeLeavesNothingBehind() {
    int events = count("outbox");
    assertThat(code(createDeal("10.00", "2026-01-05", "rep-a 50.00, rep-x 50.00"))).isEqualTo("NOT_FOUND");
    assertThat(code(cancel("deal-x"))).isEqualTo("NOT_FOUND");
    assertThat(count("deal")).isEqualTo(4);
    assertThat(count("outbox")).isEqualTo(events);
  }

  @Test
  void aDealCancelledFromManySidesIsClawedBackOnce() throws Exception {
    reset("closed");
    List<JsonNode> answers = together(8, i -> cancel("deal-2"));
    assertThat(answers.stream().filter(it -> it.path("errors").isEmpty())).hasSize(1);
    assertThat(answers.stream().filter(it -> !it.path("errors").isEmpty()).map(ApiTest::code)).hasSize(7).containsOnly("ALREADY_CANCELLED");
    assertThat(clawbacks("2026-Q2")).containsExactly("rep-a deal-2 -6900.00", "rep-b deal-2 -2400.00");
  }

  @Test
  void simultaneousCancellationsAddUp() throws Exception {
    reset("closed");
    together(3, i -> ok(cancel("deal-" + (i + 1))));
    // In whatever order they ran, everything the rep earned is taken back exactly once.
    assertThat(payout(calculate("2026-Q2").path("payouts"), "rep-a")).isEqualTo("0.00 -22500.00 0.00 0.00 -22500.00");
  }

  @Test
  void calculatingWhileDealsChangeNeverLeavesAStaleRunClosable() throws Exception {
    together(8, i -> i % 2 == 0 ? calculate("2026-Q1") : ok(createDeal("1000.00", "2026-02-0" + i, "rep-b 100.00")));
    // Runs took turns, so their times differ and one of them is the latest.
    assertThat(jdbc.sql("SELECT count(DISTINCT created_at) FROM calculation_run").query(Integer.class).single()).isEqualTo(4);
    String shown = payout(payouts("2026-Q1"), "rep-b");
    if (close("2026-Q1").path("errors").isEmpty()) {
      assertThat(shown).isEqualTo("2640.00 0.00 0.00 2640.00 0.00");
    } else {
      assertThat(payout(calculate("2026-Q1").path("payouts"), "rep-b")).isEqualTo("2640.00 0.00 0.00 2640.00 0.00");
      ok(close("2026-Q1"));
    }
  }

  private JsonNode adjust(String period, String amount) {
    return gql("mutation { addAdjustment(periodId: \"" + period + "\", repId: \"rep-a\", amount: \"" + amount
        + "\", reason: \"Correction\") { entry { id } errors { code message field } } }");
  }

  private List<String> clawbacks(String period) {
    List<String> found = new ArrayList<>();
    for (JsonNode it : gql("{ ledger(periodId: \"" + period + "\") { type rep { id } deal { id } amount } }")) {
      if (it.path("type").asString().equals("CLAWBACK")) {
        found.add(it.path("rep").path("id").asString() + " " + it.path("deal").path("id").asString() + " " + it.path("amount").asString());
      }
    }
    return found;
  }

  private int count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
  }

  private interface Step { JsonNode run(int index); }

  private static List<JsonNode> together(int times, Step step) throws Exception {
    try (ExecutorService pool = Executors.newFixedThreadPool(times)) {
      List<Callable<JsonNode>> calls = new ArrayList<>();
      for (int i = 0; i < times; i++) {
        int index = i;
        calls.add(() -> step.run(index));
      }
      List<JsonNode> answers = new ArrayList<>();
      for (Future<JsonNode> answer : pool.invokeAll(calls)) answers.add(answer.get());
      return answers;
    }
  }
}
