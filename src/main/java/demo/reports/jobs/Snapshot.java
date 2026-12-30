package demo.reports.jobs;

import java.nio.charset.StandardCharsets;

/** A finished report file. */
public record Snapshot(String id, String fileName, String csv, String sha256) {
  public byte[] bytes() { return csv.getBytes(StandardCharsets.UTF_8); }
}
