package demo.reports.support;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** HTTP Basic for GraphQL, SOAP and report files, plus the per-request bug switches. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class ApiFilter extends OncePerRequestFilter {
  private final byte[] expected;
  private final Bugs bugs;

  ApiFilter(@Value("${demo.api-user}") String user, @Value("${demo.api-password}") String password, Bugs bugs) {
    this.expected = (user + ":" + password).getBytes(StandardCharsets.UTF_8);
    this.bugs = bugs;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
    bugs.beginRequest(request.getHeader("X-Test-Bug"));
    try {
      if (isApi(request)) {
        if (bugs.isOn(Bugs.SLOW)) Thread.sleep(3_000);
        if (!signedIn(request)) {
          refuse(request, response);
          return;
        }
      }
      chain.doFilter(request, response);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      bugs.endRequest();
    }
  }

  /** The contracts (WSDL and XSD) hold no data and tools fetch them without credentials. /reports itself is a web page. */
  private static boolean isApi(HttpServletRequest request) {
    String path = request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
    boolean contract = request.getMethod().equals("GET") && (path.endsWith(".wsdl") || path.endsWith(".xsd"));
    return under(path, "/graphql") || under(path, "/ws") && !contract || path.startsWith("/reports/");
  }

  private static boolean under(String path, String root) {
    return path.equals(root) || path.startsWith(root + "/");
  }

  private boolean signedIn(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) return false;
    try {
      return MessageDigest.isEqual(expected, Base64.getDecoder().decode(header.substring(6).trim()));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static void refuse(HttpServletRequest request, HttpServletResponse response) throws IOException {
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    // The web app has its own sign-in page; this header would open the browser's dialog on top of it.
    if (request.getHeader("X-Requested-With") == null) response.setHeader("WWW-Authenticate", "Basic realm=\"demo-reports\", charset=\"UTF-8\"");
    response.setContentType("application/json");
    response.getOutputStream().write("{\"error\":\"Sign in first\"}".getBytes(StandardCharsets.UTF_8));
  }
}
