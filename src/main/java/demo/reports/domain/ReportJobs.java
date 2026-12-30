package demo.reports.domain;

import java.util.List;

/** The job API behind GraphQL and SOAP. Rule violations throw DomainException (VALIDATION or NOT_FOUND). */
public interface ReportJobs {
  /** Saves the job and its outbox event in one transaction; the same key and arguments return the same job. */
  ReportJob request(ReportType type, String periodId, String repId, String idempotencyKey);

  /** NOT_FOUND when there is no such job. */
  ReportJob get(String id);

  /** Newest first. periodId can be null (all periods); limit is 1 to 100. */
  List<ReportJob> list(String periodId, int limit);
}
