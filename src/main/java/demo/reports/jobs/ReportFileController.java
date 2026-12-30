package demo.reports.jobs;

import demo.reports.support.DomainException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The web app's download route. */
@RestController
class ReportFileController {
  private final ReportDownloads downloads;

  ReportFileController(ReportDownloads downloads) { this.downloads = downloads; }

  @GetMapping("/reports/{jobId}/file")
  ResponseEntity<byte[]> file(@PathVariable String jobId) {
    Snapshot snapshot = downloads.file(jobId);
    return ResponseEntity.ok()
        .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(snapshot.fileName()).build().toString())
        .header("X-Content-Type-Options", "nosniff")
        .cacheControl(CacheControl.noStore())
        .body(snapshot.bytes());
  }

  @ExceptionHandler
  ResponseEntity<Map<String, String>> notReady(ReportDownloads.NotReady e) { return error(409, "REPORT_NOT_READY", e.getMessage()); }

  @ExceptionHandler
  ResponseEntity<Map<String, String>> refused(DomainException e) {
    return error(e.code() == DomainException.Code.NOT_FOUND ? 404 : 400, e.code().name(), e.getMessage());
  }

  private static ResponseEntity<Map<String, String>> error(int status, String code, String message) {
    return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("code", code, "message", message));
  }
}
