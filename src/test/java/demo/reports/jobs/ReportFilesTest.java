package demo.reports.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import demo.reports.domain.JobStatus;
import demo.reports.domain.ReportJob;
import demo.reports.domain.ReportJobs;
import demo.reports.domain.ReportType;
import java.net.http.HttpRequest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Exact files from the `closed` seed after deal-2 was cancelled and Q2 calculated. */
class ReportFilesTest extends LiveApp {
  @Autowired ReportJobs jobs;
  @Autowired ReportDownloads downloads;
  @Autowired JdbcClient jdbc;

  @BeforeEach void cancelDeal2() throws Exception {
    graphql("mutation { cancelDeal(id: \"deal-2\") { errors { code message } } }");
    graphql("mutation { calculatePeriod(periodId: \"2026-Q2\") { errors { code message } } }");
  }

  @Test void closedPeriodStaysAsItWas() throws Exception {
    assertThat(csv(ReportType.REP_STATEMENT, "2026-Q1", "rep-a")).isEqualTo("""
        line_type,deal_id,customer,credit,rate,amount,reason
        COMMISSION,deal-1,Northwind,180000.00,6.00,10800.00,
        COMMISSION,deal-2,Contoso,20000.00,6.00,1200.00,
        COMMISSION,deal-2,Contoso,40000.00,9.00,3600.00,
        COMMISSION,deal-3,Fabrikam,10000.00,9.00,900.00,
        COMMISSION,deal-3,Fabrikam,50000.00,12.00,6000.00,
        CARRIED_IN,,,,,0.00,
        PAYABLE,,,,,22500.00,
        CARRIED_OUT,,,,,0.00,
        """);
    assertThat(csv(ReportType.PAYOUT_SUMMARY, "2026-Q1", null)).isEqualTo("""
        rep_id,rep_name,commission,clawbacks,adjustments,carried_in,payable,carried_out
        rep-a,Alice Park,22500.00,0.00,0.00,0.00,22500.00,0.00
        rep-b,Bruno Diaz,2400.00,0.00,0.00,0.00,2400.00,0.00
        rep-c,Carla Ruiz,36000.00,0.00,0.00,0.00,36000.00,0.00
        TOTAL,,60900.00,0.00,0.00,0.00,60900.00,0.00
        """);
    assertThat(csv(ReportType.QUOTA_ATTAINMENT, "2026-Q1", null)).isEqualTo("""
        rep_id,rep_name,quota,credited,attainment
        rep-a,Alice Park,250000.00,300000.00,120.00
        rep-b,Bruno Diaz,250000.00,40000.00,16.00
        rep-c,Carla Ruiz,250000.00,300000.00,120.00
        """);
    String planCost = csv(ReportType.PLAN_COST, "2026-Q1", null);
    List<String> plans = jdbc.sql("SELECT name FROM plan ORDER BY id").query(String.class).list();
    // plan-retro 36,000 of 300,000; plan-standard 24,900 of 340,000 = 7.3235%.
    assertThat(planCost).isEqualTo("""
        plan_id,plan_name,credited,commission,effective_rate
        plan-retro,%s,300000.00,36000.00,12.00
        plan-standard,%s,340000.00,24900.00,7.32
        """.formatted(plans.get(0), plans.get(1)));
    assertThat(csv(ReportType.CLAWBACKS_ADJUSTMENTS, "2026-Q1", null)).isEqualTo("entry_id,type,rep_id,deal_id,amount,reason,created_at\n");
  }

  @Test void clawbacksShowInTheOpenPeriod() throws Exception {
    record Entry(String id, String reason, String at) {}
    List<Entry> entries = jdbc.sql("SELECT id, reason, created_at FROM ledger_entry WHERE type = 'CLAWBACK' ORDER BY created_at, id")
        .query((rs, row) -> new Entry(rs.getString(1), rs.getString(2), demo.reports.domain.Sql.instant(rs, "created_at").toString())).list();
    assertThat(entries).hasSize(2);
    assertThat(csv(ReportType.CLAWBACKS_ADJUSTMENTS, "2026-Q2", null)).isEqualTo("""
        entry_id,type,rep_id,deal_id,amount,reason,created_at
        %s,CLAWBACK,rep-a,deal-2,-6900.00,%s,%s
        %s,CLAWBACK,rep-b,deal-2,-2400.00,%s,%s
        """.formatted(entries.get(0).id, Csv.cell(entries.get(0).reason), entries.get(0).at, entries.get(1).id, Csv.cell(entries.get(1).reason), entries.get(1).at));
    assertThat(csv(ReportType.REP_STATEMENT, "2026-Q2", "rep-a")).isEqualTo("""
        line_type,deal_id,customer,credit,rate,amount,reason
        CLAWBACK,deal-2,Contoso,,,-6900.00,%s
        CARRIED_IN,,,,,0.00,
        PAYABLE,,,,,0.00,
        CARRIED_OUT,,,,,-6900.00,
        """.formatted(Csv.cell(entries.get(0).reason)));
    assertThat(csv(ReportType.PAYOUT_SUMMARY, "2026-Q2", null)).isEqualTo("""
        rep_id,rep_name,commission,clawbacks,adjustments,carried_in,payable,carried_out
        rep-a,Alice Park,0.00,-6900.00,0.00,0.00,0.00,-6900.00
        rep-b,Bruno Diaz,0.00,-2400.00,0.00,0.00,0.00,-2400.00
        rep-c,Carla Ruiz,0.00,0.00,0.00,0.00,0.00,0.00
        TOTAL,,0.00,-9300.00,0.00,0.00,0.00,-9300.00
        """);
  }

  @Test void auditTrailListsWhatHappenedBefore() throws Exception {
    List<String> expected = jdbc.sql("SELECT event_id, type, payload->>'subjectId' AS subject, created_at FROM outbox WHERE payload->>'periodId' = '2026-Q2' ORDER BY id")
        .query((rs, row) -> "%s,%s,%s,%s\n".formatted(rs.getString(1), rs.getString(2), rs.getString(3), demo.reports.domain.Sql.instant(rs, "created_at"))).list();
    assertThat(expected).isNotEmpty();
    assertThat(csv(ReportType.AUDIT_TRAIL, "2026-Q2", null)).isEqualTo("event_id,type,subject_id,created_at\n" + String.join("", expected));
  }

  @Test void formulaCustomersAreDefused() throws Exception {
    graphql("mutation { createDeal(input: { customer: \"=1+1,x\", amount: \"100.00\", closedOn: \"2026-04-02\", splits: [{ repId: \"rep-b\", share: \"100.00\" }] }) { errors { message } } }");
    graphql("mutation { calculatePeriod(periodId: \"2026-Q2\") { errors { code message } } }");
    assertThat(csv(ReportType.REP_STATEMENT, "2026-Q2", "rep-b")).contains(",\"'=1+1,x\",100.00,6.00,6.00,\n");
  }

  @Test void fileRoute() throws Exception {
    ReportJob job = finished(ReportType.REP_STATEMENT, "2026-Q1", "rep-a");
    var file = HttpRequest.newBuilder(uri("/reports/" + job.id() + "/file"));
    assertThat(send(file.copy()).statusCode()).isEqualTo(401);
    var response = send(file.header("Authorization", SIGN_IN));
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Content-Type")).hasValue("text/csv;charset=UTF-8");
    assertThat(response.headers().firstValue("Content-Disposition")).hasValue("attachment; filename=\"rep_statement_2026-q1_rep-a.csv\"");
    assertThat(response.body()).isEqualTo(downloads.file(job.id()).csv());
    assertThat(send(HttpRequest.newBuilder(uri("/reports/job-none/file")).header("Authorization", SIGN_IN)).statusCode()).isEqualTo(404);
    testRoute("POST", "worker", "{\"paused\":true}");
    ReportJob waiting = jobs.request(ReportType.PLAN_COST, "2026-Q1", null, "waiting");
    assertThat(send(HttpRequest.newBuilder(uri("/reports/" + waiting.id() + "/file")).header("Authorization", SIGN_IN)).statusCode()).isEqualTo(409);
    assertThat(jobs.get(waiting.id()).status()).isEqualTo(JobStatus.QUEUED);
  }

  private String csv(ReportType type, String periodId, String repId) throws Exception {
    Snapshot snapshot = downloads.file(finished(type, periodId, repId).id());
    assertThat(snapshot.sha256()).isEqualTo(ReportStore.sha256(snapshot.csv()));
    return snapshot.csv();
  }

  private ReportJob finished(ReportType type, String periodId, String repId) throws Exception {
    String id = jobs.request(type, periodId, repId, type + periodId + repId).id();
    waitFor(type + " to complete", () -> jobs.get(id).status() == JobStatus.COMPLETED);
    return jobs.get(id);
  }
}
