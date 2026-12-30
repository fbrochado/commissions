package demo.reports.soap;

import demo.reports.jobs.ReportDownloads;
import demo.reports.support.DomainException;
import java.io.IOException;
import java.util.Locale;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.ws.context.MessageContext;
import org.springframework.ws.server.EndpointExceptionResolver;
import org.springframework.ws.soap.SoapBody;
import org.springframework.ws.soap.SoapFault;
import org.springframework.ws.soap.SoapMessage;
import org.w3c.dom.Element;

/** The only resolver: Spring-WS's own would put any exception's message in the answer. */
@Component
class Faults implements EndpointExceptionResolver {
  static final String GENERIC = "The request could not be processed";
  private static final Logger LOG = LoggerFactory.getLogger(Faults.class);

  @Override public boolean resolveException(MessageContext context, Object endpoint, Exception problem) {
    context.clearResponse();
    SoapBody body = ((SoapMessage) context.getResponse()).getSoapBody();
    Element detail = detail(problem);
    if (detail == null) {
      LOG.error("SOAP request failed", problem);
      body.addServerOrReceiverFault(GENERIC, Locale.ENGLISH);
      return true;
    }
    SoapFault fault = body.addClientOrSenderFault(problem.getMessage(), Locale.ENGLISH);
    try {
      TransformerFactory.newDefaultInstance().newTransformer().transform(new DOMSource(detail), fault.addFaultDetail().getResult());
    } catch (TransformerException e) {
      throw new IllegalStateException(e);
    }
    return true;
  }

  /** Null when the WSDL declares no fault for the problem. */
  private static Element detail(Exception problem) {
    return switch (problem) {
      case DomainException e when e.code() == DomainException.Code.VALIDATION -> detail("ValidationFault", e.code().name(), e.getMessage(), e.field());
      case DomainException e when e.code() == DomainException.Code.NOT_FOUND -> detail("NotFoundFault", e.code().name(), e.getMessage(), e.field());
      case ReportDownloads.NotReady e -> detail("ReportNotReadyFault", "REPORT_NOT_READY", e.getMessage(), "jobId");
      default -> null;
    };
  }

  private static Element detail(String name, String code, String message, String field) {
    Element detail = Contract.element(name);
    Contract.add(detail, "code", code);
    Contract.add(detail, "message", message);
    Contract.add(detail, "field", field);
    return detail;
  }

  /** For requests refused before Spring-WS sees them. */
  static void write(jakarta.servlet.http.HttpServletResponse response) throws IOException {
    response.reset();
    response.setStatus(500);
    response.setContentType("text/xml;charset=utf-8");
    response.getWriter().write("""
        <?xml version="1.0" encoding="UTF-8"?>
        <SOAP-ENV:Envelope xmlns:SOAP-ENV="http://schemas.xmlsoap.org/soap/envelope/"><SOAP-ENV:Body><SOAP-ENV:Fault>\
        <faultcode>SOAP-ENV:Server</faultcode><faultstring xml:lang="en">%s</faultstring>\
        </SOAP-ENV:Fault></SOAP-ENV:Body></SOAP-ENV:Envelope>""".formatted(GENERIC));
  }
}
