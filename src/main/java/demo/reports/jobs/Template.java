package demo.reports.jobs;

import demo.reports.domain.ReportType;
import java.util.List;

/** Title and column labels of a report. Changing a label means a new version, so old snapshots stay explained. */
record Template(ReportType type, int version, String title, List<String> columns) {
  static final List<Template> BUILT_IN = List.of(
      new Template(ReportType.REP_STATEMENT, 1, "Rep statement",
          List.of("line_type", "deal_id", "customer", "credit", "rate", "amount", "reason")),
      new Template(ReportType.PAYOUT_SUMMARY, 1, "Payout summary",
          List.of("rep_id", "rep_name", "commission", "clawbacks", "adjustments", "carried_in", "payable", "carried_out")),
      new Template(ReportType.QUOTA_ATTAINMENT, 1, "Quota attainment",
          List.of("rep_id", "rep_name", "quota", "credited", "attainment")),
      new Template(ReportType.PLAN_COST, 1, "Plan cost",
          List.of("plan_id", "plan_name", "credited", "commission", "effective_rate")),
      new Template(ReportType.CLAWBACKS_ADJUSTMENTS, 1, "Clawbacks and adjustments",
          List.of("entry_id", "type", "rep_id", "deal_id", "amount", "reason", "created_at")),
      new Template(ReportType.AUDIT_TRAIL, 1, "Audit trail",
          List.of("event_id", "type", "subject_id", "created_at")));
}
