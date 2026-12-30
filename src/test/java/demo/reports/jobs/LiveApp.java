package demo.reports.jobs;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole app over HTTP, reset to the `closed` seed before each test. Databases come from the environment. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {"TEST_MODE=true", "APP_ENV=test", "API_USER=tester", "API_PASSWORD=only-for-tests"})
public abstract class LiveApp {
  protected static final String SIGN_IN = "Basic " + Base64.getEncoder().encodeToString("tester:only-for-tests".getBytes(StandardCharsets.UTF_8));
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final JsonMapper JSON = JsonMapper.shared();

  @LocalServerPort protected int port;

  @BeforeEach void reset() throws Exception {
    testRoute("POST", "reset", "{\"seed\":\"closed\"}");
    testRoute("PUT", "clock", "{\"now\":\"2026-04-05T12:00:00Z\"}");
  }

  protected void testRoute(String method, String path, String json) throws Exception {
    var response = send(HttpRequest.newBuilder(uri("/__test__/" + path)).method(method, BodyPublishers.ofString(json)).header("Content-Type", "application/json"));
    if (response.statusCode() >= 300) throw new AssertionError(path + " answered " + response.statusCode() + " " + response.body());
  }

  protected URI uri(String path) { return URI.create("http://localhost:" + port + path); }

  protected static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return HTTP.send(request.timeout(Duration.ofSeconds(30)).build(), BodyHandlers.ofString());
  }

  protected JsonNode graphql(String query) throws Exception {
    var response = send(HttpRequest.newBuilder(uri("/graphql")).header("Authorization", SIGN_IN).header("Content-Type", "application/json")
        .POST(BodyPublishers.ofString(JSON.writeValueAsString(Map.of("query", query)))));
    JsonNode answer = JSON.readTree(response.body());
    if (answer.has("errors") || Pattern.compile("\"errors\":\\[\\{").matcher(response.body()).find()) throw new AssertionError(response.body());
    return answer.get("data");
  }

  protected static void waitFor(String what, BooleanSupplier done) throws InterruptedException {
    long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
    while (!done.getAsBoolean()) {
      if (System.nanoTime() > deadline) throw new AssertionError("Timed out waiting for " + what);
      Thread.sleep(20);
    }
  }
}
