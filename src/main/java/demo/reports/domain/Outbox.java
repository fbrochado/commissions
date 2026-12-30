package demo.reports.domain;

import demo.reports.support.AppClock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Writes events; the relay in the jobs package publishes them. Payload always has subjectId and periodId. */
@Component
public class Outbox {
  private final JdbcClient jdbc;
  private final AppClock clock;
  private final JsonMapper json;

  Outbox(JdbcClient jdbc, AppClock clock, JsonMapper json) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.json = json;
  }

  /** Fails without a transaction: the event must commit with the change it describes. */
  @Transactional(propagation = Propagation.MANDATORY)
  public String add(String type, String subjectId, String periodId, Map<String, ?> data) {
    return add(Ids.next("event"), type, subjectId, periodId, data, clock.now());
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public String add(String eventId, String type, String subjectId, String periodId, Map<String, ?> data, Instant at) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("subjectId", subjectId);
    payload.put("periodId", periodId);
    payload.putAll(data);
    jdbc.sql("INSERT INTO outbox (event_id, type, payload, created_at) VALUES (:id, :type, :payload::jsonb, :at)")
        .param("id", eventId).param("type", type).param("payload", json.writeValueAsString(payload))
        .param("at", Sql.ts(at)).update();
    return eventId;
  }
}
