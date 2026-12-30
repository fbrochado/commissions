package demo.reports.domain;

import java.time.Instant;
import java.util.List;

/**
 * The rows of each report, in their final order, as they stood when the run was made. Money is cents, rates and
 * percentages are basis points; calc.Decimals.format() prints both with two places.
 */
public interface ReportData {
  /** lineType: COMMISSION, CLAWBACK, ADJUSTMENT, CARRIED_IN, PAYABLE or CARRIED_OUT. Null means an empty column. */
  record StatementLine(String lineType, String dealId, String customer, Long creditCents, Long rateBp, long amountCents, String reason) {}

  record PayoutLine(String repId, String repName, long commissionCents, long clawbackCents, long adjustmentCents,
      long carriedInCents, long payableCents, long carriedOutCents) {}

  record QuotaLine(String repId, String repName, long quotaCents, long creditedCents, long attainmentBp) {}

  record PlanCostLine(String planId, String planName, long creditedCents, long commissionCents, long effectiveRateBp) {}

  record EntryLine(String entryId, String type, String repId, String dealId, long amountCents, String reason, Instant createdAt) {}

  record AuditLine(String eventId, String type, String subjectId, Instant createdAt) {}

  List<StatementLine> repStatement(String runId, String repId);

  /** Without the TOTAL row. */
  List<PayoutLine> payoutSummary(String runId);

  List<QuotaLine> quotaAttainment(String runId);

  List<PlanCostLine> planCost(String runId);

  /** The run's period, entries the run had already counted. */
  List<EntryLine> clawbacksAdjustments(String runId);

  /** Events of the job's period from before the job was requested, so a retry gives the same rows. */
  List<AuditLine> auditTrail(String jobId);
}
