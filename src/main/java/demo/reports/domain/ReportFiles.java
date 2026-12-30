package demo.reports.domain;

import java.util.Optional;

/** Implemented by the jobs package: GraphQL shows a finished job's file name and hash, which live in MongoDB. */
public interface ReportFiles {
  record FileInfo(String fileName, String sha256) {}

  Optional<FileInfo> find(String snapshotId);
}
