package demo.reports.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class Runs {
  private final JdbcClient jdbc;

  Runs(JdbcClient jdbc) { this.jdbc = jdbc; }

  public Optional<Run> latest(String periodId) {
    return find("SELECT id, period_id, created_at FROM calculation_run WHERE period_id = :id ORDER BY created_at DESC LIMIT 1", periodId);
  }

  Run get(String id) {
    return find("SELECT id, period_id, created_at FROM calculation_run WHERE id = :id", id).orElseThrow();
  }

  void insert(Run run) {
    jdbc.sql("INSERT INTO calculation_run (id, period_id, created_at) VALUES (:id, :period, :at)")
        .param("id", run.id()).param("period", run.periodId()).param("at", Sql.ts(run.createdAt())).update();
    for (Run.Payout payout : run.payouts()) {
      jdbc.sql("""
          INSERT INTO payout (run_id, rep_id, credited_cents, quota_cents, commission_cents, clawback_cents, adjustment_cents,
            carried_in_cents, payable_cents, carried_out_cents)
          VALUES (:run, :rep, :credited, :quota, :commission, :clawback, :adjustment, :carriedIn, :payable, :carriedOut)
          """).param("run", run.id()).param("rep", payout.repId()).param("credited", payout.creditedCents())
          .param("quota", payout.quotaCents()).param("commission", payout.commissionCents()).param("clawback", payout.clawbackCents())
          .param("adjustment", payout.adjustmentCents()).param("carriedIn", payout.carriedInCents())
          .param("payable", payout.payableCents()).param("carriedOut", payout.carriedOutCents()).update();
    }
  }

  private Optional<Run> find(String sql, String id) {
    return jdbc.sql(sql).param("id", id)
        .query((rs, row) -> new Run(rs.getString("id"), rs.getString("period_id"), Sql.instant(rs, "created_at"), List.of())).optional()
        .map(run -> new Run(run.id(), run.periodId(), run.createdAt(), payouts(run.id())));
  }

  private List<Run.Payout> payouts(String runId) {
    return jdbc.sql("SELECT * FROM payout WHERE run_id = :id ORDER BY rep_id COLLATE \"C\"").param("id", runId)
        .query((rs, row) -> new Run.Payout(rs.getString("rep_id"), rs.getLong("credited_cents"), rs.getLong("quota_cents"),
            rs.getLong("commission_cents"), rs.getLong("clawback_cents"), rs.getLong("adjustment_cents"),
            rs.getLong("carried_in_cents"), rs.getLong("payable_cents"), rs.getLong("carried_out_cents"))).list();
  }
}
