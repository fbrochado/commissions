package demo.reports.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record Deal(String id, String customer, long amountCents, LocalDate closedOn, String periodId, Status status,
    Instant cancelledAt, List<Split> splits) {
  public enum Status { BOOKED, CANCELLED }

  public record Split(String repId, int shareBp, long creditCents) {}
}
