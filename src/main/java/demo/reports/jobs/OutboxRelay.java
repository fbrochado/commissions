package demo.reports.jobs;

import demo.reports.domain.Sql;
import demo.reports.jobs.ReportStore.AuditEvent;
import demo.reports.support.AppClock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Copies outbox events into the audit feed. A crash before marking them sends them again, which changes nothing. */
@Component
class OutboxRelay {
  private static final Duration IDLE = Duration.ofMillis(200);
  private static final int BATCH = 200;

  private record Row(long id, AuditEvent event) {}

  private static final RowMapper<Row> ROW = (rs, row) -> new Row(rs.getLong("id"),
      new AuditEvent(rs.getString("event_id"), rs.getString("type"), rs.getString("payload"), Sql.instant(rs, "created_at")));

  private final JdbcClient jdbc;
  private final ReportStore store;
  private final AppClock clock;

  OutboxRelay(JdbcClient jdbc, ReportStore store, AppClock clock) {
    this.jdbc = jdbc;
    this.store = store;
    this.clock = clock;
  }

  Duration runOnce() {
    // By published_at, not by the last id seen: a transaction with a lower id may commit later.
    List<Row> rows = jdbc.sql("SELECT * FROM outbox WHERE published_at IS NULL ORDER BY id LIMIT " + BATCH).query(ROW).list();
    if (rows.isEmpty()) return IDLE;
    store.saveEvents(rows.stream().map(Row::event).toList());
    jdbc.sql("UPDATE outbox SET published_at = :now WHERE id IN (:ids)")
        .param("now", Sql.ts(clock.now())).param("ids", rows.stream().map(Row::id).toList()).update();
    return Duration.ZERO;
  }

  /** Makes the feed equal to the outbox, in place, so it also works beside a running app. Returns the event count. */
  long rebuild() {
    long last = 0;
    long count = 0;
    while (true) {
      List<Row> rows = jdbc.sql("SELECT * FROM outbox WHERE id > :last ORDER BY id LIMIT " + BATCH).param("last", last).query(ROW).list();
      if (rows.isEmpty()) break;
      store.saveEvents(rows.stream().map(Row::event).toList());
      last = rows.getLast().id();
      count += rows.size();
    }
    store.forEachEventIds(BATCH, ids -> {
      Set<String> unknown = new HashSet<>(ids);
      jdbc.sql("SELECT event_id FROM outbox WHERE event_id IN (:ids)").param("ids", ids).query(String.class).list().forEach(unknown::remove);
      store.deleteEvents(unknown);
    });
    return count;
  }
}
