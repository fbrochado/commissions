package demo.reports.jobs;

import static demo.reports.calc.Decimals.format;

import demo.reports.domain.ReportData;
import demo.reports.domain.ReportData.PayoutLine;
import demo.reports.domain.ReportJob;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.ToLongFunction;
import org.springframework.stereotype.Component;

/** Turns a job's rows into its CSV. The same job always gives the same bytes. */
@Component
class ReportWriter {
  private final ReportData data;

  ReportWriter(ReportData data) { this.data = data; }

  String csv(ReportJob job, Template template) {
    Csv csv = new Csv().row(template.columns());
    rows(job).forEach(csv::row);
    return csv.toString();
  }

  static String fileName(ReportJob job) {
    String rep = job.repId() == null ? "" : "_" + job.repId();
    return (job.type() + "_" + job.periodId() + rep + ".csv").toLowerCase(Locale.ROOT);
  }

  private List<List<String>> rows(ReportJob job) {
    return switch (job.type()) {
      case REP_STATEMENT -> data.repStatement(job.runId(), job.repId()).stream().map(line ->
          row(line.lineType(), line.dealId(), line.customer(), money(line.creditCents()), money(line.rateBp()), format(line.amountCents()), line.reason())).toList();
      case PAYOUT_SUMMARY -> payoutSummary(data.payoutSummary(job.runId()));
      case QUOTA_ATTAINMENT -> data.quotaAttainment(job.runId()).stream().map(line ->
          row(line.repId(), line.repName(), format(line.quotaCents()), format(line.creditedCents()), format(line.attainmentBp()))).toList();
      case PLAN_COST -> data.planCost(job.runId()).stream().map(line ->
          row(line.planId(), line.planName(), format(line.creditedCents()), format(line.commissionCents()), format(line.effectiveRateBp()))).toList();
      case CLAWBACKS_ADJUSTMENTS -> data.clawbacksAdjustments(job.runId()).stream().map(line ->
          row(line.entryId(), line.type(), line.repId(), line.dealId(), format(line.amountCents()), line.reason(), line.createdAt().toString())).toList();
      case AUDIT_TRAIL -> data.auditTrail(job.id()).stream().map(line ->
          row(line.eventId(), line.type(), line.subjectId(), line.createdAt().toString())).toList();
    };
  }

  private static List<List<String>> payoutSummary(List<PayoutLine> lines) {
    List<List<String>> rows = new java.util.ArrayList<>(lines.stream().map(line -> row(line.repId(), line.repName(),
        format(line.commissionCents()), format(line.clawbackCents()), format(line.adjustmentCents()),
        format(line.carriedInCents()), format(line.payableCents()), format(line.carriedOutCents()))).toList());
    rows.add(row("TOTAL", null, total(lines, PayoutLine::commissionCents), total(lines, PayoutLine::clawbackCents),
        total(lines, PayoutLine::adjustmentCents), total(lines, PayoutLine::carriedInCents),
        total(lines, PayoutLine::payableCents), total(lines, PayoutLine::carriedOutCents)));
    return rows;
  }

  private static String total(List<PayoutLine> lines, ToLongFunction<PayoutLine> column) {
    return format(lines.stream().mapToLong(column).reduce(0, Math::addExact));
  }

  private static String money(Long value) { return value == null ? null : format(value); }

  /** List.of refuses the nulls that stand for empty columns. */
  private static List<String> row(String... values) { return Arrays.asList(values); }
}
