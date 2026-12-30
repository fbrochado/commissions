package demo.reports.domain;

import demo.reports.support.AppClock;
import demo.reports.support.Bugs;
import demo.reports.support.DomainException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class JdbcReportJobs implements ReportJobs {
  private final JdbcClient jdbc;
  private final Periods periods;
  private final Reps reps;
  private final Runs runs;
  private final Outbox outbox;
  private final AppClock clock;
  private final Bugs bugs;

  JdbcReportJobs(JdbcClient jdbc, Periods periods, Reps reps, Runs runs, Outbox outbox, AppClock clock, Bugs bugs) {
    this.jdbc = jdbc;
    this.periods = periods;
    this.reps = reps;
    this.runs = runs;
    this.outbox = outbox;
    this.clock = clock;
    this.bugs = bugs;
  }

  @Override
  @Transactional
  public ReportJob request(ReportType type, String periodId, String repId, String idempotencyKey) {
    if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 100 || idempotencyKey.indexOf('\0') >= 0) {
      throw DomainException.validation("idempotencyKey", "Must be 1 to 100 characters");
    }
    // Before anything else: a repeated request gets its job even when the data has moved on.
    Optional<ReportJob> earlier = byKey(idempotencyKey);
    if (earlier.isPresent()) return same(earlier.get(), type, periodId, repId);
    if (type == ReportType.REP_STATEMENT && repId == null) throw DomainException.validation("repId", "REP_STATEMENT needs a rep");
    if (type != ReportType.REP_STATEMENT && repId != null) throw DomainException.validation("repId", "Only REP_STATEMENT takes a rep");
    Period period = periods.get(periodId);
    if (repId != null) reps.require(repId, "repId");
    String runId = runs.latest(periodId).map(Run::id).orElse(null);
    if (runId == null && type != ReportType.AUDIT_TRAIL) throw DomainException.validation("periodId", period.name() + " has no calculation yet");

    String id = Ids.next("job");
    int added = jdbc.sql("""
        INSERT INTO report_job (id, idempotency_key, type, period_id, rep_id, run_id, requested_at)
        VALUES (:id, :key, :type, :period, :rep, :run, :at) ON CONFLICT (idempotency_key) DO NOTHING
        """).param("id", id).param("key", idempotencyKey).param("type", type.name()).param("period", periodId)
        .param("rep", repId, Types.VARCHAR).param("run", runId, Types.VARCHAR).param("at", Sql.ts(clock.now())).update();
    // Lost the race against a request with the same key.
    if (added == 0) return same(byKey(idempotencyKey).orElseThrow(), type, periodId, repId);
    // Still inside the transaction, so the worker can't see the job first.
    bugs.rememberJob(id);
    outbox.add("REPORT_REQUESTED", id, periodId, Map.of("reportType", type.name()));
    return get(id);
  }

  @Override
  public ReportJob get(String id) {
    return jdbc.sql("SELECT * FROM report_job WHERE id = :id").param("id", id).query(JdbcReportJobs::map).optional()
        .orElseThrow(() -> DomainException.notFound("jobId", "Report job", id));
  }

  @Override
  public List<ReportJob> list(String periodId, int limit) {
    if (limit < 1 || limit > 100) throw DomainException.validation("limit", "Must be between 1 and 100");
    if (periodId != null) periods.get(periodId);
    return jdbc.sql("""
        SELECT * FROM report_job WHERE :period::text IS NULL OR period_id = :period
        ORDER BY requested_at DESC, id COLLATE "C" DESC LIMIT :limit
        """).param("period", periodId, Types.VARCHAR).param("limit", limit).query(JdbcReportJobs::map).list();
  }

  private Optional<ReportJob> byKey(String key) {
    return jdbc.sql("SELECT * FROM report_job WHERE idempotency_key = :key").param("key", key).query(JdbcReportJobs::map).optional();
  }

  private static ReportJob same(ReportJob job, ReportType type, String periodId, String repId) {
    if (job.type() == type && job.periodId().equals(periodId) && Objects.equals(job.repId(), repId)) return job;
    throw DomainException.validation("idempotencyKey", "Already used for a different report");
  }

  private static ReportJob map(ResultSet rs, int row) throws SQLException {
    return new ReportJob(rs.getString("id"), rs.getString("idempotency_key"), ReportType.valueOf(rs.getString("type")),
        rs.getString("period_id"), rs.getString("rep_id"), rs.getString("run_id"), JobStatus.valueOf(rs.getString("status")),
        rs.getInt("attempts"), Sql.instant(rs, "requested_at"), Sql.instant(rs, "completed_at"), rs.getString("error"), rs.getString("snapshot_id"));
  }
}
