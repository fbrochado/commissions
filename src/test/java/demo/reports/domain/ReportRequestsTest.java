package demo.reports.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import demo.reports.support.ApiTest;
import demo.reports.support.Bugs;
import demo.reports.support.DomainException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class ReportRequestsTest extends ApiTest {
  @Autowired
  private ReportJobs jobs;
  @Autowired
  private ReportData data;
  @Autowired
  private Bugs bugs;
  @Autowired
  private JdbcClient jdbc;

  @BeforeEach
  void start() {
    reset("closed");
  }

  @Test
  void theSameKeyReturnsTheSameJob() {
    ReportJob job = jobs.request(ReportType.REP_STATEMENT, "2026-Q1", "rep-a", "key-1");
    assertThat(job.runId()).isNotNull();
    assertThat(jobs.request(ReportType.REP_STATEMENT, "2026-Q1", "rep-a", "key-1").id()).isEqualTo(job.id());
    refused("idempotencyKey", DomainException.Code.VALIDATION, () -> jobs.request(ReportType.REP_STATEMENT, "2026-Q1", "rep-b", "key-1"));
    assertThat(jobs.list("2026-Q1", 20)).extracting(ReportJob::id).containsExactly(job.id());
    assertThat(jobs.list("2026-Q2", 20)).isEmpty();
    assertThat(events()).isEqualTo(1);
  }

  @Test
  void simultaneousRequestsWithOneKeyMakeOneJob() throws Exception {
    Callable<String> request = () -> jobs.request(ReportType.PAYOUT_SUMMARY, "2026-Q1", null, "shared").id();
    Set<String> ids = new HashSet<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
      for (var id : pool.invokeAll(Collections.nCopies(8, request))) ids.add(id.get());
    }
    assertThat(ids).hasSize(1);
    assertThat(events()).isEqualTo(1);
  }

  @Test
  void refusesWhatMakesNoSense() {
    refused("repId", DomainException.Code.VALIDATION, () -> jobs.request(ReportType.REP_STATEMENT, "2026-Q1", null, "k"));
    refused("repId", DomainException.Code.VALIDATION, () -> jobs.request(ReportType.PLAN_COST, "2026-Q1", "rep-a", "k"));
    refused("repId", DomainException.Code.NOT_FOUND, () -> jobs.request(ReportType.REP_STATEMENT, "2026-Q1", "rep-x", "k"));
    refused("periodId", DomainException.Code.NOT_FOUND, () -> jobs.request(ReportType.PLAN_COST, "2030-Q1", null, "k"));
    refused("periodId", DomainException.Code.VALIDATION, () -> jobs.request(ReportType.PLAN_COST, "2026-Q2", null, "k"));
    refused("idempotencyKey", DomainException.Code.VALIDATION, () -> jobs.request(ReportType.PLAN_COST, "2026-Q1", null, "k".repeat(101)));
    refused("jobId", DomainException.Code.NOT_FOUND, () -> jobs.get("job-x"));
    refused("limit", DomainException.Code.VALIDATION, () -> jobs.list(null, 101));
    assertThat(jobs.request(ReportType.AUDIT_TRAIL, "2026-Q2", null, "k").runId()).isNull();
  }

  @Test
  void reportRowsOfTheClosedQuarter() {
    String run = jobs.request(ReportType.PAYOUT_SUMMARY, "2026-Q1", null, "k").runId();
    assertThat(data.repStatement(run, "rep-a")).extracting(it -> it.lineType() + " " + it.dealId() + " " + it.rateBp() + " " + it.amountCents()).containsExactly(
        "COMMISSION deal-1 600 1080000", "COMMISSION deal-2 600 120000", "COMMISSION deal-2 900 360000", "COMMISSION deal-3 900 90000",
        "COMMISSION deal-3 1200 600000", "CARRIED_IN null null 0", "PAYABLE null null 2250000", "CARRIED_OUT null null 0");
    assertThat(data.payoutSummary(run)).extracting(it -> it.repName() + " " + it.payableCents())
        .containsExactly("Alice Park 2250000", "Bruno Diaz 240000", "Carla Ruiz 3600000");
    assertThat(data.quotaAttainment(run)).extracting(ReportData.QuotaLine::attainmentBp).containsExactly(12_000L, 1_600L, 12_000L);
    assertThat(data.planCost(run)).containsExactly(new ReportData.PlanCostLine("plan-retro", "Retroactive", 30_000_000, 3_600_000, 1_200),
        new ReportData.PlanCostLine("plan-standard", "Standard", 34_000_000, 2_490_000, 732));
    assertThat(data.clawbacksAdjustments(run)).isEmpty();
  }

  @Test
  void aReportShowsOnlyWhatItsRunCounted() {
    ok(cancel("deal-2"));
    calculate("2026-Q2");
    ReportJob before = jobs.request(ReportType.CLAWBACKS_ADJUSTMENTS, "2026-Q2", null, "before");
    ok(cancel("deal-1"));
    calculate("2026-Q2");
    ReportJob after = jobs.request(ReportType.CLAWBACKS_ADJUSTMENTS, "2026-Q2", null, "after");
    assertThat(data.clawbacksAdjustments(before.runId())).extracting(ReportData.EntryLine::amountCents).containsExactly(-690_000L, -240_000L);
    assertThat(data.clawbacksAdjustments(after.runId())).extracting(ReportData.EntryLine::amountCents).containsExactly(-690_000L, -240_000L, -1_200_000L);
    assertThat(data.repStatement(before.runId(), "rep-a")).extracting(it -> it.lineType() + " " + it.amountCents())
        .containsExactly("CLAWBACK -690000", "CARRIED_IN 0", "PAYABLE 0", "CARRIED_OUT -690000");
  }

  @Test
  void theAuditTrailStopsAtItsOwnRequest() {
    // Held, so the worker's own events don't mix in.
    testRoute("POST", "/worker", "{\"paused\":true}");
    ReportJob first = jobs.request(ReportType.AUDIT_TRAIL, "2026-Q1", null, "one");
    ReportJob second = jobs.request(ReportType.AUDIT_TRAIL, "2026-Q1", null, "two");
    assertThat(data.auditTrail(first.id())).extracting(ReportData.AuditLine::type)
        .containsExactly("DEAL_CREATED", "DEAL_CREATED", "DEAL_CREATED", "DEAL_CREATED", "PERIOD_CALCULATED", "PERIOD_CLOSED");
    assertThat(data.auditTrail(second.id())).extracting(ReportData.AuditLine::subjectId).contains(first.id()).doesNotContain(second.id());
  }

  @Test
  void aJobRequestedWithTheBugOnMustFailLater() {
    ReportJob healthy = jobs.request(ReportType.PLAN_COST, "2026-Q1", null, "healthy");
    String broken = ok(gql("mutation { requestReport(type: PLAN_COST, periodId: \"2026-Q1\", idempotencyKey: \"broken\") { job { id } errors { code } } }",
        "report-job-fails")).path("job").path("id").asString();
    assertThat(bugs.jobMustFail(healthy.id())).isFalse();
    assertThat(bugs.jobMustFail(broken)).isTrue();
  }

  private int events() {
    return jdbc.sql("SELECT count(*) FROM outbox WHERE type = 'REPORT_REQUESTED'").query(Integer.class).single();
  }

  private static void refused(String field, DomainException.Code code, Runnable action) {
    assertThatThrownBy(action::run).isInstanceOfSatisfying(DomainException.class, e -> {
      assertThat(e.code()).isEqualTo(code);
      assertThat(e.field()).isEqualTo(field);
    });
  }
}
