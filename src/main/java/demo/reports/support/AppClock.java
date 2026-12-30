package demo.reports.support;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The only source of time. In test mode it starts frozen at the seed date. */
@Component
public class AppClock {
  public static final Instant SEED_START = Instant.parse("2026-04-05T12:00:00Z");

  private volatile Instant frozen;

  public AppClock(@Value("${demo.test-mode:false}") boolean testMode) {
    this.frozen = testMode ? SEED_START : null;
  }

  /** Cut to microseconds, which is what PostgreSQL stores. */
  public Instant now() {
    Instant fixed = frozen;
    return (fixed == null ? Instant.now() : fixed).truncatedTo(ChronoUnit.MICROS);
  }

  /** Dates are UTC. */
  public LocalDate today() {
    return LocalDate.ofInstant(now(), ZoneOffset.UTC);
  }

  /** Freezes the clock; null returns to real time. Only the test routes call this. */
  public void freeze(Instant instant) {
    frozen = instant;
  }
}
