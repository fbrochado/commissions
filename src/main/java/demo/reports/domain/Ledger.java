package demo.reports.domain;

import demo.reports.calc.Commission;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Append-only: the database refuses updates and deletes. */
@Repository
public class Ledger {
  private final JdbcClient jdbc;

  Ledger(JdbcClient jdbc) { this.jdbc = jdbc; }

  /** Everything ever posted, including the commission lines of superseded runs. repId can be null. */
  public List<LedgerEntry> list(String periodId, String repId) {
    return jdbc.sql("""
        SELECT id, type, rep_id, period_id, deal_id, amount_cents, reason, created_at FROM ledger_entry
        WHERE period_id = :period AND (:rep::text IS NULL OR rep_id = :rep) ORDER BY created_at, id COLLATE "C"
        """).param("period", periodId).param("rep", repId, Types.VARCHAR)
        .query((rs, row) -> new LedgerEntry(rs.getString("id"), LedgerEntry.Type.valueOf(rs.getString("type")), rs.getString("rep_id"),
            rs.getString("period_id"), rs.getString("deal_id"), rs.getLong("amount_cents"), rs.getString("reason"),
            Sql.instant(rs, "created_at"))).list();
  }

  void commission(String runId, String periodId, String repId, Commission.Line line, Instant at) {
    jdbc.sql("""
        INSERT INTO ledger_entry (id, type, rep_id, period_id, deal_id, run_id, plan_version_id, tier_position, credit_cents, rate_bp, amount_cents, created_at)
        VALUES (:id, 'COMMISSION', :rep, :period, :deal, :run, :version, :tier, :credit, :rate, :amount, :at)
        """).param("id", Ids.next("entry")).param("rep", repId).param("period", periodId).param("deal", line.dealId())
        .param("run", runId).param("version", line.planVersionId()).param("tier", line.tier()).param("credit", line.creditCents())
        .param("rate", line.rateBp()).param("amount", line.amountCents()).param("at", Sql.ts(at)).update();
  }

  /** A clawback or an adjustment. */
  LedgerEntry post(LedgerEntry.Type type, String repId, String periodId, String dealId, long amountCents, String reason, Instant at) {
    LedgerEntry entry = new LedgerEntry(Ids.next("entry"), type, repId, periodId, dealId, amountCents, reason, at);
    jdbc.sql("""
        INSERT INTO ledger_entry (id, type, rep_id, period_id, deal_id, amount_cents, reason, created_at)
        VALUES (:id, :type, :rep, :period, :deal, :amount, :reason, :at)
        """).param("id", entry.id()).param("type", type.name()).param("rep", repId).param("period", periodId)
        .param("deal", dealId, Types.VARCHAR).param("amount", amountCents).param("reason", reason).param("at", Sql.ts(at)).update();
    return entry;
  }

  /** Totals per rep of one kind of entry. */
  Map<String, Long> totals(String periodId, LedgerEntry.Type type) {
    return list(periodId, null).stream().filter(entry -> entry.type() == type)
        .collect(Collectors.groupingBy(LedgerEntry::repId, Collectors.summingLong(LedgerEntry::amountCents)));
  }

  /** What a rep has been credited so far for a closed period: its closing run, plus clawbacks its deals caused later. */
  long creditedFor(String periodId, String closingRunId, String repId) {
    return jdbc.sql("""
        SELECT coalesce(sum(l.amount_cents), 0)::bigint FROM ledger_entry l LEFT JOIN deal d ON d.id = l.deal_id
        WHERE l.rep_id = :rep AND (l.run_id = :run OR l.type = 'CLAWBACK' AND d.period_id = :period)
        """).param("rep", repId).param("run", closingRunId).param("period", periodId).query(Long.class).single();
  }

  /** What one deal earned a rep in a run. */
  long dealCommission(String runId, String repId, String dealId) {
    return jdbc.sql("SELECT coalesce(sum(amount_cents), 0)::bigint FROM ledger_entry WHERE run_id = :run AND rep_id = :rep AND deal_id = :deal")
        .param("run", runId).param("rep", repId).param("deal", dealId).query(Long.class).single();
  }

  private record Used(String dealId, String versionId) {}

  /** The plan version that priced each of a rep's deals in a run. */
  Map<String, String> versionsUsed(String runId, String repId) {
    return jdbc.sql("SELECT DISTINCT deal_id, plan_version_id FROM ledger_entry WHERE run_id = :run AND rep_id = :rep")
        .param("run", runId).param("rep", repId)
        .query((rs, row) -> new Used(rs.getString("deal_id"), rs.getString("plan_version_id"))).list().stream()
        .collect(Collectors.toMap(Used::dealId, Used::versionId));
  }
}
