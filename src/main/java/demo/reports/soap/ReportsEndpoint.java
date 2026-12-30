package demo.reports.soap;

import static demo.reports.soap.Contract.NS;
import static demo.reports.soap.Contract.add;
import static demo.reports.soap.Contract.addGroup;
import static demo.reports.soap.Contract.element;
import static demo.reports.soap.Contract.text;

import demo.reports.domain.ReportJob;
import demo.reports.domain.ReportJobs;
import demo.reports.domain.ReportType;
import demo.reports.jobs.ReportDownloads;
import demo.reports.support.Bugs;
import java.util.Base64;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;
import org.w3c.dom.Element;

/** Translates between the WSDL and the services. Requests arrive already checked against the XSD. */
@Endpoint
class ReportsEndpoint {
  private static final int DEFAULT_LIMIT = 20;

  private final ReportJobs jobs;
  private final ReportDownloads downloads;
  private final Bugs bugs;

  ReportsEndpoint(ReportJobs jobs, ReportDownloads downloads, Bugs bugs) {
    this.jobs = jobs;
    this.downloads = downloads;
    this.bugs = bugs;
  }

  @PayloadRoot(namespace = NS, localPart = "RequestReport")
  @ResponsePayload Element request(@RequestPayload Element request) {
    Element response = element("RequestReportResponse");
    addJob(response, jobs.request(ReportType.valueOf(text(request, "reportType")), text(request, "periodId"),
        text(request, "repId"), text(request, "idempotencyKey")));
    return response;
  }

  @PayloadRoot(namespace = NS, localPart = "GetReportStatus")
  @ResponsePayload Element status(@RequestPayload Element request) {
    Element response = element("GetReportStatusResponse");
    addJob(response, jobs.get(text(request, "jobId")));
    return response;
  }

  @PayloadRoot(namespace = NS, localPart = "DownloadReport")
  @ResponsePayload Element download(@RequestPayload Element request) {
    var download = downloads.download(text(request, "jobId"));
    Element response = element("DownloadReportResponse");
    add(response, "fileName", download.snapshot().fileName());
    add(response, "contentType", "text/csv; charset=utf-8");
    add(response, "sha256", download.snapshot().sha256());
    add(response, "totalPayable", download.totalPayable());
    add(response, "content", Base64.getEncoder().encodeToString(download.snapshot().bytes()));
    return response;
  }

  @PayloadRoot(namespace = NS, localPart = "ListReports")
  @ResponsePayload Element list(@RequestPayload Element request) {
    String limit = text(request, "limit");
    // The XSD type allows spaces around a number.
    int size = limit == null ? DEFAULT_LIMIT : Integer.parseInt(limit.strip());
    Element response = element("ListReportsResponse");
    jobs.list(text(request, "periodId"), size).forEach(job -> addJob(response, job));
    return response;
  }

  private void addJob(Element response, ReportJob job) {
    Element target = addGroup(response, "job");
    add(target, "jobId", job.id());
    add(target, "reportType", job.type());
    add(target, "periodId", job.periodId());
    add(target, "repId", job.repId());
    add(target, "status", bugs.isOn(Bugs.CONTRACT_BREAK) ? "DONE" : job.status());
    add(target, "requestedAt", job.requestedAt());
    add(target, "completedAt", job.completedAt());
    add(target, "error", job.error());
  }
}
