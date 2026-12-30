package demo.reports.domain;

import demo.reports.calc.Decimals;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcReportData implements ReportData {
  private final JdbcClient jdbc;
  private final Runs runs;
  private final Reps reps;

  JdbcReportData(JdbcClient jdbc, Runs runs, Reps reps) {
    this.jdbc = jdbc;
    this.runs = runs;
    this.reps = reps;
  }

  @Override
  public List<StatementLine> repStatement(String runId, String repId) {
    List<StatementLine> lines = new ArrayList<>(jdbc.sql("""
        SELECT l.deal_id, d.customer, l.credit_cents, l.rate_bp, l.amount_cents FROM ledger_entry l JOIN deal d ON d.id = l.deal_id
        WHERE l.run_id = :run AND l.rep_id = :rep ORDER BY d.closed_on, d.id COLLATE "C", l.tier_position
        """).param("run", runId).param("rep", repId)
        .query((rs, row) -> new StatementLine("COMMISSION", rs.getString("deal_id"), rs.getString("customer"), rs.getLong("credit_cents"),
            rs.getLong("rate_bp"), rs.getLong("amount_cents"), null)).list());
    lines.addAll(jdbc.sql("""
        SELECT l.type, l.deal_id, d.customer, l.amount_cents, l.reason FROM calculation_run r JOIN ledger_entry l ON l.period_id = r.period_id
        LEFT JOIN deal d ON d.id = l.deal_id
        WHERE r.id = :run AND l.rep_id = :rep AND l.type <> 'COMMISSION' AND l.created_at < r.created_at
        ORDER BY l.type = 'ADJUSTMENT', l.created_at, l.id COLLATE "C"
        """).param("run", runId).param("rep", repId)
        .query((rs, row) -> new StatementLine(rs.getString("type"), rs.getString("deal_id"), rs.getString("customer"), null, null,
            rs.getLong("amount_cents"), rs.getString("reason"))).list());
    // A rep the run had nothing for still gets a statement, with zeros.
    Run.Payout payout = runs.get(runId).payouts().stream().filter(it -> it.repId().equals(repId)).findFirst()
        .orElse(new Run.Payout(repId, 0, 0, 0, 0, 0, 0, 0, 0));
    lines.add(new StatementLine("CARRIED_IN", null, null, null, null, payout.carriedInCents(), null));
    lines.add(new StatementLine("PAYABLE", null, null, null, null, payout.payableCents(), null));
    lines.add(new StatementLine("CARRIED_OUT", null, null, null, null, payout.carriedOutCents(), null));
    return lines;
  }

  @Override
  public List<PayoutLine> payoutSummary(String runId) {
    Map<String, String> names = names();
    return runs.get(runId).payouts().stream().map(it -> new PayoutLine(it.repId(), names.get(it.repId()), it.commissionCents(),
        it.clawbackCents(), it.adjustmentCents(), it.carriedInCents(), it.payableCents(), it.carriedOutCents())).toList();
  }

  @Override
  public List<QuotaLine> quotaAttainment(String runId) {
    Map<String, String> names = names();
    return runs.get(runId).payouts().stream().map(it -> new QuotaLine(it.repId(), names.get(it.repId()), it.quotaCents(),
        it.creditedCents(), Decimals.percentBp(it.creditedCents(), it.quotaCents()))).toList();
  }

  @Override
  public List<PlanCostLine> planCost(String runId) {
    return jdbc.sql("""
        SELECT p.id, p.name, coalesce(sum(l.credit_cents), 0)::bigint AS credited, coalesce(sum(l.amount_cents), 0)::bigint AS commission
        FROM plan p LEFT JOIN plan_version v ON v.plan_id = p.id LEFT JOIN ledger_entry l ON l.plan_version_id = v.id AND l.run_id = :run
        GROUP BY p.id, p.name ORDER BY p.id COLLATE "C"
        """).param("run", runId).query((rs, row) -> new PlanCostLine(rs.getString("id"), rs.getString("name"), rs.getLong("credited"),
            rs.getLong("commission"), Decimals.percentBp(rs.getLong("commission"), rs.getLong("credited")))).list();
  }

  @Override
  public List<EntryLine> clawbacksAdjustments(String runId) {
    return jdbc.sql("""
        SELECT l.* FROM calculation_run r JOIN ledger_entry l ON l.period_id = r.period_id
        WHERE r.id = :run AND l.type <> 'COMMISSION' AND l.created_at < r.created_at ORDER BY l.created_at, l.id COLLATE "C"
        """).param("run", runId).query((rs, row) -> new EntryLine(rs.getString("id"), rs.getString("type"), rs.getString("rep_id"),
            rs.getString("deal_id"), rs.getLong("amount_cents"), rs.getString("reason"), Sql.instant(rs, "created_at"))).list();
  }

  @Override
  public List<AuditLine> auditTrail(String jobId) {
    return jdbc.sql("""
        SELECT o.event_id, o.type, o.payload->>'subjectId' AS subject_id, o.created_at FROM report_job j
        JOIN outbox request ON request.type = 'REPORT_REQUESTED' AND request.payload->>'subjectId' = j.id
        JOIN outbox o ON o.payload->>'periodId' = j.period_id AND o.id < request.id
        WHERE j.id = :job ORDER BY o.id
        """).param("job", jobId).query((rs, row) -> new AuditLine(rs.getString("event_id"), rs.getString("type"),
            rs.getString("subject_id"), Sql.instant(rs, "created_at"))).list();
  }

  private Map<String, String> names() {
    return reps.all().stream().collect(Collectors.toMap(Rep::id, Rep::name));
  }
}
