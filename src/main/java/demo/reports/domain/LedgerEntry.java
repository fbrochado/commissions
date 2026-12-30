package demo.reports.domain;

import java.time.Instant;

/** dealId and reason can be null. */
public record LedgerEntry(String id, Type type, String repId, String periodId, String dealId, long amountCents, String reason, Instant createdAt) {
  public enum Type { COMMISSION, CLAWBACK, ADJUSTMENT }
}
