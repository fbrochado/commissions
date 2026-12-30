package demo.reports.domain;

import java.time.Instant;
import java.time.LocalDate;

public record Period(String id, String name, LocalDate startsOn, LocalDate endsOn, Status status, Instant closedAt, Instant changedAt) {
  public enum Status { OPEN, CLOSED }

  public boolean closed() { return status == Status.CLOSED; }
}
