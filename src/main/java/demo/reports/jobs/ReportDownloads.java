package demo.reports.jobs;

import demo.reports.calc.Decimals;
import demo.reports.domain.JobStatus;
import demo.reports.domain.ReportData;
import demo.reports.domain.ReportData.PayoutLine;
import demo.reports.domain.ReportJob;
import demo.reports.domain.ReportJobs;
import demo.reports.domain.ReportType;
import org.springframework.stereotype.Component;

/** Finished files, for SOAP and for the web app. */
@Component
public class ReportDownloads {
  /** totalPayable is null for reports that don't have one. */
  public record Download(Snapshot snapshot, String totalPayable) {}

  public static class NotReady extends RuntimeException {
    NotReady(ReportJob job) {
      super(job.status() == JobStatus.FAILED ? "Report " + job.id() + " failed, request it again" : "Report " + job.id() + " is not ready yet");
    }
  }

  private final ReportJobs jobs;
  private final ReportStore store;
  private final ReportData data;

  ReportDownloads(ReportJobs jobs, ReportStore store, ReportData data) {
    this.jobs = jobs;
    this.store = store;
    this.data = data;
  }

  public Snapshot file(String jobId) { return file(jobs.get(jobId)); }

  public Download download(String jobId) {
    ReportJob job = jobs.get(jobId);
    return new Download(file(job), totalPayable(job));
  }

  private Snapshot file(ReportJob job) {
    if (job.status() != JobStatus.COMPLETED) throw new NotReady(job);
    return store.snapshot(job.snapshotId()).orElseThrow(() -> new IllegalStateException("Missing snapshot " + job.snapshotId()));
  }

  /** The run never changes, so this always matches the file. */
  private String totalPayable(ReportJob job) {
    if (job.type() != ReportType.PAYOUT_SUMMARY && job.type() != ReportType.REP_STATEMENT) return null;
    return Decimals.format(data.payoutSummary(job.runId()).stream()
        .filter(line -> job.repId() == null || job.repId().equals(line.repId()))
        .mapToLong(PayoutLine::payableCents).reduce(0, Math::addExact));
  }
}
