package demo.reports.domain;

import demo.reports.support.AppClock;
import demo.reports.support.DomainException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class Periods {
  private static final String SELECT = "SELECT id, name, starts_on, ends_on, status, closed_at, changed_at FROM period";

  private final JdbcClient jdbc;
  private final AppClock clock;

  Periods(JdbcClient jdbc, AppClock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  /** In date order. */
  public List<Period> all() {
    return jdbc.sql(SELECT + " ORDER BY starts_on").query(Periods::map).list();
  }

  /**
   * Every change starts here. A clawback or a carry-over reaches into later periods, so all rows are locked, always in
   * date order: writers take turns and can't deadlock. NO KEY keeps report requests, which only reference a period, going.
   */
  List<Period> lockAll() {
    return jdbc.sql(SELECT + " ORDER BY starts_on FOR NO KEY UPDATE").query(Periods::map).list();
  }

  static Period require(List<Period> periods, String id) {
    return periods.stream().filter(period -> period.id().equals(id)).findFirst()
        .orElseThrow(() -> DomainException.notFound("periodId", "Period", id));
  }

  public Period get(String id) {
    return require(all(), id);
  }

  /**
   * Marks the period as changed and returns that time. Always later than its last run and never earlier than its last
   * change, even when the clock is frozen or was set back: closing and the reports compare these times.
   */
  Instant touch(String id) {
    Instant at = after(clock.now(), lastRunAt(id));
    Instant changedAt = get(id).changedAt();
    if (at.isBefore(changedAt)) at = changedAt;
    jdbc.sql("UPDATE period SET changed_at = :at WHERE id = :id").param("at", Sql.ts(at)).param("id", id).update();
    return at;
  }

  /** The time of a new run: later than the last change and the last run. */
  Instant nextRunAt(Period period) {
    return after(after(clock.now(), period.changedAt()), lastRunAt(period.id()));
  }

  void close(String id) {
    jdbc.sql("UPDATE period SET status = 'CLOSED', closed_at = :at WHERE id = :id")
        .param("at", Sql.ts(clock.now())).param("id", id).update();
  }

  private Instant lastRunAt(String id) {
    return jdbc.sql("SELECT created_at FROM calculation_run WHERE period_id = :id ORDER BY created_at DESC LIMIT 1")
        .param("id", id).query((rs, row) -> Sql.instant(rs, "created_at")).optional().orElse(null);
  }

  /** now, or a microsecond after the previous time when now isn't later. */
  private static Instant after(Instant now, Instant previous) {
    return previous == null || now.isAfter(previous) ? now : previous.plus(1, ChronoUnit.MICROS);
  }

  private static Period map(ResultSet rs, int row) throws SQLException {
    return new Period(rs.getString("id"), rs.getString("name"), rs.getObject("starts_on", LocalDate.class),
        rs.getObject("ends_on", LocalDate.class), Period.Status.valueOf(rs.getString("status")),
        Sql.instant(rs, "closed_at"), Sql.instant(rs, "changed_at"));
  }
}
