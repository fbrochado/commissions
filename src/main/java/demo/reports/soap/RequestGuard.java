package demo.reports.soap;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParserFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Refuses bodies that are too big, not XML, too deep or carry a DOCTYPE, before anything builds a message of them. */
class RequestGuard extends OncePerRequestFilter {
  static final int MAX_BYTES = 1024 * 1024;
  private static final int MAX_DEPTH = 50;
  private static final Logger LOG = LoggerFactory.getLogger(RequestGuard.class);

  private final SAXParserFactory parsers = SAXParserFactory.newDefaultNSInstance();

  RequestGuard() throws Exception {
    parsers.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
    // Without a DOCTYPE there are no entities to expand and nothing external to fetch.
    parsers.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
  }

  @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
    if (!"POST".equals(request.getMethod())) {
      chain.doFilter(request, response);
      return;
    }
    // The declared length can be missing or wrong, so the bytes are counted.
    byte[] body = request.getInputStream().readNBytes(MAX_BYTES + 1);
    if (body.length > MAX_BYTES) {
      refuse(response, "body over 1 MB");
      return;
    }
    try {
      parsers.newSAXParser().parse(new ByteArrayInputStream(body), new DepthLimit());
    } catch (Exception e) {
      refuse(response, e.getMessage());
      return;
    }
    try {
      chain.doFilter(new Replayed(request, body), response);
    } catch (ServletException | IOException | RuntimeException e) {
      if (response.isCommitted()) throw e;
      LOG.error("SOAP request failed", e);
      Faults.write(response);
    }
  }

  private static void refuse(HttpServletResponse response, String why) throws IOException {
    LOG.info("SOAP request refused: {}", why);
    Faults.write(response);
  }

  private static final class DepthLimit extends DefaultHandler {
    private int depth;
    @Override public void startElement(String uri, String name, String qualified, Attributes attributes) throws SAXException {
      if (++depth > MAX_DEPTH) throw new SAXException("Elements nested too deep");
    }
    @Override public void endElement(String uri, String name, String qualified) { depth--; }
  }

  /** The body was read already, so it is served again from memory. */
  private static final class Replayed extends HttpServletRequestWrapper {
    private final ByteArrayInputStream body;

    Replayed(HttpServletRequest request, byte[] body) {
      super(request);
      this.body = new ByteArrayInputStream(body);
    }

    @Override public ServletInputStream getInputStream() {
      return new ServletInputStream() {
        @Override public int read() { return body.read(); }
        @Override public int read(byte[] target, int offset, int length) { return body.read(target, offset, length); }
        @Override public boolean isFinished() { return body.available() == 0; }
        @Override public boolean isReady() { return true; }
        @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
      };
    }
  }
}
