package demo.reports.domain;

import java.time.Instant;

/** A report_job row. repId, runId, completedAt, error and snapshotId can be null. */
public record ReportJob(String id, String idempotencyKey, ReportType type, String periodId, String repId, String runId,
    JobStatus status, int attempts, Instant requestedAt, Instant completedAt, String error, String snapshotId) {}
