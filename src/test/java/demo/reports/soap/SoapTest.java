package demo.reports.soap;

import static org.assertj.core.api.Assertions.assertThat;

import demo.reports.domain.JobStatus;
import demo.reports.domain.ReportJobs;
import demo.reports.jobs.LiveApp;
import java.io.StringReader;
import java.net.Socket;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.dom.DOMSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

class SoapTest extends LiveApp {
  private static final String ENVELOPE = "http://schemas.xmlsoap.org/soap/envelope/";
  @Autowired ReportJobs jobs;
  @Autowired Contract contract;

  @Test void requestStatusDownloadAndList() throws Exception {
    String request = "<RequestReport xmlns=\"urn:demo:reports:v1\"><reportType>REP_STATEMENT</reportType><periodId>2026-Q1</periodId><repId>rep-a</repId><idempotencyKey>flow</idempotencyKey></RequestReport>";
    String id = text(answer(request), "jobId");
    assertThat(text(answer(request), "jobId")).as("same key, same job").isEqualTo(id);
    waitFor("the job", () -> jobs.get(id).status() == JobStatus.COMPLETED);

    Element status = answer(op("GetReportStatus", "<r:jobId>" + id + "</r:jobId>"));
    assertThat(status.getLocalName()).isEqualTo("GetReportStatusResponse");
    assertThat(text(status, "status")).isEqualTo("COMPLETED");
    assertThat(text(status, "repId")).isEqualTo("rep-a");

    Element file = answer(op("DownloadReport", "<r:jobId>" + id + "</r:jobId>"));
    byte[] content = Base64.getDecoder().decode(text(file, "content"));
    assertThat(new String(content, StandardCharsets.UTF_8)).startsWith("line_type,").contains("PAYABLE,,,,,22500.00,\n");
    assertThat(text(file, "sha256")).isEqualTo(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content)));
    assertThat(text(file, "fileName")).isEqualTo("rep_statement_2026-q1_rep-a.csv");
    assertThat(text(file, "totalPayable")).isEqualTo("22500.00");

    Element list = answer(op("ListReports", "<r:periodId>2026-Q1</r:periodId><r:limit> 5 </r:limit>"));
    assertThat(list.getChildNodes().getLength()).isEqualTo(1);
    assertThat(answer(op("ListReports", "<r:periodId>2026-Q3</r:periodId>")).getChildNodes().getLength()).isZero();
  }

  @ParameterizedTest
  @CsvSource({"PAYOUT_SUMMARY,60900.00", "PLAN_COST,"})
  void totalPayableOnlyWhereItMeansSomething(String type, String total) throws Exception {
    String id = text(answer(op("RequestReport", "<r:reportType>" + type + "</r:reportType><r:periodId>2026-Q1</r:periodId><r:idempotencyKey>t</r:idempotencyKey>")), "jobId");
    waitFor("the job", () -> jobs.get(id).status() == JobStatus.COMPLETED);
    assertThat(text(answer(op("DownloadReport", "<r:jobId>" + id + "</r:jobId>")), "totalPayable")).isEqualTo(total);
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "GetReportStatus | <r:jobId>job-none</r:jobId> | NotFoundFault | NOT_FOUND | jobId",
      "GetReportStatus | <r:jobId>not an id!</r:jobId> | ValidationFault | VALIDATION | jobId",
      "GetReportStatus | '' | ValidationFault | VALIDATION | GetReportStatus",
      "ListReports | <r:limit>101</r:limit> | ValidationFault | VALIDATION | limit",
      "ListReports | <r:periodId>2030-Q1</r:periodId> | NotFoundFault | NOT_FOUND | periodId",
      "RequestReport | <r:reportType>PDF</r:reportType><r:periodId>2026-Q1</r:periodId><r:idempotencyKey>k</r:idempotencyKey> | ValidationFault | VALIDATION | reportType",
      "RequestReport | <r:reportType>REP_STATEMENT</r:reportType><r:periodId>2026-Q1</r:periodId><r:idempotencyKey>k</r:idempotencyKey> | ValidationFault | VALIDATION | repId",
      "RequestReport | <r:reportType>PLAN_COST</r:reportType><r:periodId>2026-Q2</r:periodId><r:idempotencyKey>k</r:idempotencyKey> | ValidationFault | VALIDATION | periodId"})
  void declaredFaults(String operation, String body, String fault, String code, String field) throws Exception {
    Element detail = declaredFault(post(op(operation, body)), fault);
    assertThat(text(detail, "code")).isEqualTo(code);
    assertThat(text(detail, "field")).isEqualTo(field);
    assertThat(text(detail, "message")).isNotBlank().doesNotContain("cvc-");
  }

  @Test void sameKeyOtherArguments() throws Exception {
    String body = "<r:reportType>%s</r:reportType><r:periodId>2026-Q1</r:periodId><r:idempotencyKey>same</r:idempotencyKey>";
    answer(op("RequestReport", body.formatted("PLAN_COST")));
    assertThat(text(declaredFault(post(op("RequestReport", body.formatted("PAYOUT_SUMMARY"))), "ValidationFault"), "field")).isEqualTo("idempotencyKey");
  }

  @Test void unfinishedAndFailedReportsAreNotReady() throws Exception {
    testRoute("POST", "worker", "{\"paused\":true}");
    String body = op("RequestReport", "<r:reportType>PLAN_COST</r:reportType><r:periodId>2026-Q1</r:periodId><r:idempotencyKey>%s</r:idempotencyKey>");
    String queued = text(answer(body.formatted("queued")), "jobId");
    String download = op("DownloadReport", "<r:jobId>%s</r:jobId>");
    assertThat(text(declaredFault(post(download.formatted(queued)), "ReportNotReadyFault"), "code")).isEqualTo("REPORT_NOT_READY");

    String failing = text(payload(send(soap(body.formatted("failing")).header("X-Test-Bug", "report-job-fails"))), "jobId");
    testRoute("POST", "worker", "{\"paused\":false}");
    waitFor("both jobs", () -> jobs.get(failing).status() == JobStatus.FAILED && jobs.get(queued).status() == JobStatus.COMPLETED);
    declaredFault(post(download.formatted(failing)), "ReportNotReadyFault");
    Element status = answer(op("GetReportStatus", "<r:jobId>" + failing + "</r:jobId>"));
    assertThat(text(status, "status")).isEqualTo("FAILED");
    assertThat(text(status, "error")).doesNotContain("Bug").doesNotContain("Exception");
  }

  @Test void contractBreakAnswersOutsideTheXsd() throws Exception {
    String body = op("RequestReport", "<r:reportType>PLAN_COST</r:reportType><r:periodId>2026-Q1</r:periodId><r:idempotencyKey>b</r:idempotencyKey>");
    var response = send(soap(body).header("X-Test-Bug", "contract-break"));
    assertThat(response.statusCode()).isEqualTo(200);
    Element payload = payload(response);
    assertThat(text(payload, "status")).isEqualTo("DONE");
    assertThat(contract.check(new DOMSource(payload))).isPresent();
    assertThat(text(answer(body), "status")).as("only that one request").isNotEqualTo("DONE");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "<!DOCTYPE x><x/>",
      "<!DOCTYPE x SYSTEM \"http://127.0.0.1:1/x.dtd\"><x/>",
      "<!DOCTYPE x [<!ENTITY a SYSTEM \"file:///etc/passwd\">]><x>&a;</x>"})
  void doctypeIsRefused(String xml) throws Exception { genericFault(post(xml)); }

  @Test void doctypeInFrontOfAValidEnvelopeIsRefused() throws Exception {
    String envelope = envelope(op("ListReports", ""));
    assertThat(raw(envelope).statusCode()).isEqualTo(200);
    genericFault(raw("<!DOCTYPE SOAP-ENV:Envelope>" + envelope));
  }

  @Test void entityExpansionIsRefused() throws Exception {
    StringBuilder bomb = new StringBuilder("<!DOCTYPE x [<!ENTITY a0 \"lol\">");
    for (int i = 1; i < 10; i++) bomb.append("<!ENTITY a%d \"%s\">".formatted(i, ("&a" + (i - 1) + ";").repeat(10)));
    genericFault(raw(bomb + "]>" + envelope(op("GetReportStatus", "<r:jobId>&a9;</r:jobId>"))));
  }

  @Test void bodiesOverOneMegabyteAreRefused() throws Exception {
    String envelope = envelope(op("ListReports", ""));
    int spare = RequestGuard.MAX_BYTES - envelope.length();
    assertThat(raw(envelope + " ".repeat(spare)).statusCode()).as("exactly 1 MB").isEqualTo(200);
    genericFault(raw(envelope + " ".repeat(spare + 1)));
    // Without a Content-Length.
    byte[] big = (envelope + " ".repeat(spare + 1)).getBytes(StandardCharsets.UTF_8);
    genericFault(send(soap("").POST(BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(big)))));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "not xml", "<x/>", "<open>", "{\"json\":true}"})
  void anythingElseIsAGenericFault(String body) throws Exception { genericFault(raw(body)); }

  @Test void unknownOperationsAndEmptyBodiesAreGenericFaults() throws Exception {
    genericFault(post(op("DropReports", "")));
    genericFault(post(""));
    genericFault(post("<ListReports xmlns=\"urn:other\"/>"));
    genericFault(raw("<a>".repeat(60) + "</a>".repeat(60)));
    genericFault(raw("<e:Envelope xmlns:e=\"http://www.w3.org/2003/05/soap-envelope\"><e:Body/></e:Envelope>"));
  }

  @Test void signInIsNeeded() throws Exception {
    var request = HttpRequest.newBuilder(uri("/ws")).header("Content-Type", "text/xml").POST(BodyPublishers.ofString(envelope(op("ListReports", ""))));
    assertThat(send(request).statusCode()).isEqualTo(401);
  }

  @Test void wsdlNamesTheHostTheClientUsed() throws Exception {
    var wsdl = send(HttpRequest.newBuilder(uri("/ws/reports.wsdl")));
    assertThat(wsdl.statusCode()).isEqualTo(200);
    assertThat(wsdl.body()).contains("location=\"http://localhost:" + port + "/ws\"").contains("schemaLocation=\"reports-types.xsd\"");
    assertThat(send(HttpRequest.newBuilder(uri("/ws/reports-types.xsd"))).body()).contains("targetNamespace=\"urn:demo:reports:v1\"").contains("name=\"RequestReport\"");
    // The JDK client won't send another Host, so this one is written by hand.
    try (Socket socket = new Socket("localhost", port)) {
      socket.getOutputStream().write("GET /ws/reports.wsdl HTTP/1.1\r\nHost: reports.example.test:8080\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
      assertThat(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).contains("location=\"http://reports.example.test:8080/ws\"");
    }
  }

  private static String op(String name, String children) { return "<r:%s xmlns:r=\"urn:demo:reports:v1\">%s</r:%s>".formatted(name, children, name); }

  private static String envelope(String body) {
    return "<SOAP-ENV:Envelope xmlns:SOAP-ENV=\"" + ENVELOPE + "\"><SOAP-ENV:Body>" + body + "</SOAP-ENV:Body></SOAP-ENV:Envelope>";
  }

  private HttpRequest.Builder soap(String body) {
    return HttpRequest.newBuilder(uri("/ws")).header("Authorization", SIGN_IN).header("Content-Type", "text/xml; charset=utf-8").header("SOAPAction", "\"\"")
        .POST(BodyPublishers.ofString(envelope(body)));
  }

  private HttpResponse<String> post(String body) throws Exception { return body.startsWith("<!") ? raw(body) : send(soap(body)); }

  private HttpResponse<String> raw(String body) throws Exception { return send(soap("").POST(BodyPublishers.ofString(body))); }

  /** A successful answer's payload, checked against the XSD. */
  private Element answer(String body) throws Exception {
    var response = post(body);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    Element payload = payload(response);
    assertThat(contract.check(new DOMSource(payload))).isEmpty();
    return payload;
  }

  private static Element payload(HttpResponse<String> response) throws Exception {
    var document = DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder().parse(new InputSource(new StringReader(response.body())));
    return (Element) document.getElementsByTagNameNS(ENVELOPE, "Body").item(0).getFirstChild();
  }

  private Element declaredFault(HttpResponse<String> response, String name) throws Exception {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(500);
    Element fault = payload(response);
    assertThat(fault.getElementsByTagName("faultcode").item(0).getTextContent()).endsWith(":Client");
    Element detail = (Element) fault.getElementsByTagName("detail").item(0).getFirstChild();
    assertThat(detail.getLocalName()).isEqualTo(name);
    assertThat(contract.check(new DOMSource(detail))).isEmpty();
    return detail;
  }

  private static void genericFault(HttpResponse<String> response) throws Exception {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(500);
    assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/xml");
    Element fault = payload(response);
    assertThat(fault.getLocalName()).isEqualTo("Fault");
    assertThat(fault.getElementsByTagName("faultcode").item(0).getTextContent()).endsWith(":Server");
    assertThat(fault.getElementsByTagName("faultstring").item(0).getTextContent()).isEqualTo("The request could not be processed");
    assertThat(fault.getElementsByTagName("detail").getLength()).isZero();
  }

  private static String text(Element parent, String name) {
    var found = parent.getElementsByTagNameNS(Contract.NS, name);
    return found.getLength() == 0 ? null : found.item(0).getTextContent();
  }
}
