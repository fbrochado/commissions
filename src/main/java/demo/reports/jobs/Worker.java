package demo.reports.jobs;

import demo.reports.domain.JobStatus;
import demo.reports.domain.ReportJob;
import demo.reports.domain.ReportType;
import demo.reports.domain.Sql;
import demo.reports.support.AppClock;
import demo.reports.support.Bugs;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Makes the requested reports. Each database call commits on its own, so nothing is held while rendering, and a crash
 * between any two leaves a RUNNING job whose lease runs out and is claimed again.
 */
@Component
class Worker {
  static final Duration LEASE = Duration.ofSeconds(30);
  static final int MAX_ATTEMPTS = 3;
  private static final Logger LOG = LoggerFactory.getLogger(Worker.class);
  private static final Duration IDLE = Duration.ofMillis(200);
  private static final String FAILED = "The report could not be generated. Request it again.";

  private final JdbcClient jdbc;
  private final ReportWriter writer;
  private final ReportStore store;
  private final AppClock clock;
  private final Bugs bugs;

  Worker(JdbcClient jdbc, ReportWriter writer, ReportStore store, AppClock clock, Bugs bugs) {
    this.jdbc = jdbc;
    this.writer = writer;
    this.store = store;
    this.clock = clock;
    this.bugs = bugs;
  }

  /** One job at most. Returns how long to wait before the next. */
  Duration runOnce() {
    ReportJob job = claim().orElse(null);
    if (job == null) return IDLE;
    try {
      saveSnapshot(job);
      complete(job);
      return Duration.ZERO;
    } catch (RuntimeException e) {
      LOG.warn("Report job {} failed on attempt {}", job.id(), job.attempts(), e);
      giveBack(job);
      return IDLE.multipliedBy(job.attempts());
    }
  }

  /** SKIP LOCKED lets several workers claim at once without waiting for, or getting, the same job. */
  Optional<ReportJob> claim() {
    var now = clock.now();
    return jdbc.sql("""
        UPDATE report_job SET status = 'RUNNING', attempts = attempts + 1, lease_until = :lease WHERE id = (
          SELECT id FROM report_job WHERE status = 'QUEUED' OR (status = 'RUNNING' AND lease_until <= :now)
          ORDER BY requested_at, id LIMIT 1 FOR UPDATE SKIP LOCKED)
        RETURNING *""")
        .param("lease", Sql.ts(now.plus(LEASE))).param("now", Sql.ts(now))
        .query((rs, row) -> new ReportJob(rs.getString("id"), rs.getString("idempotency_key"), ReportType.valueOf(rs.getString("type")),
            rs.getString("period_id"), rs.getString("rep_id"), rs.getString("run_id"), JobStatus.valueOf(rs.getString("status")),
            rs.getInt("attempts"), Sql.instant(rs, "requested_at"), Sql.instant(rs, "completed_at"), rs.getString("error"), rs.getString("snapshot_id")))
        .optional();
  }

  void saveSnapshot(ReportJob job) {
    // An earlier attempt may have crashed after saving: its file is final.
    if (store.hasSnapshot(job.id())) return;
    if (job.attempts() > MAX_ATTEMPTS) throw new IllegalStateException("The last attempt ended without a snapshot");
    if (bugs.jobMustFail(job.id())) throw new IllegalStateException("Bug switch " + Bugs.REPORT_JOB_FAILS);
    Template template = store.template(job.type());
    store.save(job, template.version(), ReportWriter.fileName(job), writer.csv(job, template), clock.now());
  }

  /** False when the lease ran out and another worker took over; `attempts` tells the two apart. */
  boolean complete(ReportJob job) {
    return jdbc.sql("""
        UPDATE report_job SET status = 'COMPLETED', completed_at = :now, snapshot_id = :snapshot, lease_until = NULL, error = NULL
        WHERE id = :id AND status = 'RUNNING' AND attempts = :attempts""")
        .param("now", Sql.ts(clock.now())).param("snapshot", ReportStore.snapshotId(job.id()))
        .param("id", job.id()).param("attempts", job.attempts()).update() == 1;
  }

  void giveBack(ReportJob job) {
    boolean last = job.attempts() >= MAX_ATTEMPTS;
    jdbc.sql("""
        UPDATE report_job SET status = :status, completed_at = :completed::timestamptz, error = :error, lease_until = NULL
        WHERE id = :id AND status = 'RUNNING' AND attempts = :attempts""")
        .param("status", last ? "FAILED" : "QUEUED").param("completed", last ? Sql.ts(clock.now()) : null)
        .param("error", last ? FAILED : null).param("id", job.id()).param("attempts", job.attempts()).update();
  }
}
