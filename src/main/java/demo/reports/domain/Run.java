package demo.reports.domain;

import java.time.Instant;
import java.util.List;

public record Run(String id, String periodId, Instant createdAt, List<Payout> payouts) {
  public record Payout(String repId, long creditedCents, long quotaCents, long commissionCents, long clawbackCents,
      long adjustmentCents, long carriedInCents, long payableCents, long carriedOutCents) {}
}
