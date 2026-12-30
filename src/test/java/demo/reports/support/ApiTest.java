package demo.reports.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the whole app against real databases (DATABASE_URL, MONGO_URL) and talks to it over HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"demo.test-mode=true", "demo.api-user=tester", "demo.api-password=secret"})
public abstract class ApiTest {
  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final JsonMapper JSON = JsonMapper.shared();
  private static final String BASIC = "Basic " + Base64.getEncoder().encodeToString("tester:secret".getBytes(StandardCharsets.UTF_8));
  private static final String PAYOUT = "rep { id } credited attainment commission clawbacks adjustments carriedIn payable carriedOut";

  @Value("${local.server.port}")
  private int port;

  /** Headers are name, value, name, value. */
  protected HttpResponse<String> send(String method, String path, String body, String... headers) {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    if (body != null) request.setHeader("Content-Type", "application/json");
    for (int i = 0; i < headers.length; i += 2) request.setHeader(headers[i], headers[i + 1]);
    try {
      return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new AssertionError(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }

  protected void testRoute(String method, String path, String body) {
    HttpResponse<String> response = send(method, "/__test__" + path, body);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(204);
  }

  protected void reset(String seed) {
    testRoute("POST", "/reset", "{\"seed\":\"" + seed + "\"}");
  }

  /** The whole answer, with bugs on for this request only. */
  protected JsonNode answer(String query, String... bugs) {
    String body = JSON.writeValueAsString(Map.of("query", query));
    HttpResponse<String> response = bugs.length == 0 ? send("POST", "/graphql", body, "Authorization", BASIC)
        : send("POST", "/graphql", body, "Authorization", BASIC, "X-Test-Bug", String.join(",", bugs));
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body());
  }

  /** The data of the query's only field. */
  protected JsonNode gql(String query, String... bugs) {
    JsonNode answer = answer(query, bugs);
    assertThat(answer.has("errors")).as(answer.toString()).isFalse();
    return answer.path("data").iterator().next();
  }

  protected JsonNode calculate(String period, String... bugs) {
    return ok(gql("mutation { calculatePeriod(periodId: \"" + period + "\") { run { id createdAt payouts { " + PAYOUT + " } } errors { code message field } } }", bugs)).path("run");
  }

  protected JsonNode close(String period) {
    return gql("mutation { closePeriod(periodId: \"" + period + "\") { period { id status closedAt } errors { code message field } } }");
  }

  protected JsonNode cancel(String deal, String... bugs) {
    return gql("mutation { cancelDeal(id: \"" + deal + "\") { deal { id status cancelledAt } errors { code message field } } }", bugs);
  }

  /** Splits like "rep-a 60.00, rep-b 40.00". */
  protected JsonNode createDeal(String amount, String closedOn, String splits, String... bugs) {
    return sendDeal("customer: \"Acme\"", amount, closedOn, splits, bugs);
  }

  protected JsonNode createDealWithKey(String key, String customer, String amount, String closedOn, String splits) {
    return sendDeal("idempotencyKey: \"" + key + "\", customer: \"" + customer + "\"", amount, closedOn, splits, new String[0]);
  }

  private JsonNode sendDeal(String first, String amount, String closedOn, String splits, String[] bugs) {
    String list = splits.replaceAll("([\\w-]+) ([\\d.]+)", "{ repId: \"$1\", share: \"$2\" }");
    return gql("mutation { createDeal(input: { " + first + ", amount: \"" + amount + "\", closedOn: \"" + closedOn + "\", splits: [" + list
        + "] }) { deal { id status period { id } splits { rep { id } share credit } } errors { code message field } } }", bugs);
  }

  protected JsonNode payouts(String period) {
    return gql("{ payouts(periodId: \"" + period + "\") { " + PAYOUT + " } }");
  }

  protected static JsonNode ok(JsonNode payload) {
    assertThat(payload.path("errors").isEmpty()).as(payload.toString()).isTrue();
    return payload;
  }

  /** The error code of a refused mutation. */
  protected static String code(JsonNode payload) {
    assertThat(payload.path("errors").size()).as(payload.toString()).isEqualTo(1);
    return payload.path("errors").path(0).path("code").asString();
  }

  /** One rep's payout, as "commission clawbacks carriedIn payable carriedOut". */
  protected static String payout(JsonNode payouts, String rep) {
    for (JsonNode it : payouts) {
      if (it.path("rep").path("id").asString().equals(rep)) {
        return String.join(" ", it.path("commission").asString(), it.path("clawbacks").asString(), it.path("carriedIn").asString(),
            it.path("payable").asString(), it.path("carriedOut").asString());
      }
    }
    throw new AssertionError("No payout for " + rep + " in " + payouts);
  }
}
