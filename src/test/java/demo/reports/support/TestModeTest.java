package demo.reports.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

class TestModeTest extends ApiTest {
  @Autowired
  private AppClock clock;

  @BeforeEach
  void start() {
    reset("default");
  }

  @Test
  void seeds() {
    reset("empty");
    assertThat(gql("{ deals { totalCount } }").path("totalCount").asInt()).isZero();
    assertThat(gql("{ reps { id } }").size()).isEqualTo(3);
    reset("closed");
    assertThat(gql("{ periods { status } }").path(0).path("status").asString()).isEqualTo("CLOSED");
    assertThat(payout(payouts("2026-Q1"), "rep-c")).startsWith("36000.00");
  }

  @Test
  void theClockFreezesAndReturns() {
    testRoute("PUT", "/clock", "{\"now\":\"2026-08-01T00:00:00Z\"}");
    assertThat(clock.now()).isEqualTo(Instant.parse("2026-08-01T00:00:00Z"));
    testRoute("PUT", "/clock", "null");
    assertThat(Duration.between(clock.now(), Instant.now()).abs()).isLessThan(Duration.ofMinutes(1));
    reset("default");
    assertThat(clock.now()).isEqualTo(AppClock.SEED_START);
    testRoute("PUT", "/clock", "{\"now\":null}");
    assertThat(clock.now()).isNotEqualTo(AppClock.SEED_START);
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {"POST | /reset | {\"seed\":\"huge\"}", "POST | /reset | {", "PUT | /clock | {\"now\":\"tomorrow\"}", "PUT | /clock | {}",
      "PUT | /bugs | {\"bugs\":[\"typo\"]}", "PUT | /bugs | {}", "POST | /worker | {}"})
  void refusesBadInput(String method, String path, String body) {
    assertThat(send(method, "/__test__" + path, body).statusCode()).isEqualTo(400);
  }

  @Test
  void onlyTakesJson() {
    // Form data is curl's default, and Spring would take the body apart.
    assertThat(send("POST", "/__test__/reset", "{\"seed\":\"default\"}", "Content-Type", "application/x-www-form-urlencoded").statusCode()).isEqualTo(415);
    assertThat(send("POST", "/__test__/reset", null).statusCode()).isEqualTo(204);
  }

  @Test
  void clawbackReversesDeal() {
    reset("closed");
    ok(cancel("deal-2", "clawback-reverses-deal"));
    assertThat(payout(calculate("2026-Q2").path("payouts"), "rep-a")).isEqualTo("0.00 -4800.00 0.00 0.00 -4800.00");
  }

  @Test
  void roundHalfEven() {
    ok(createDeal("100.75", "2026-04-10", "rep-a 100.00"));
    assertThat(payout(calculate("2026-Q2", "round-half-even").path("payouts"), "rep-a")).startsWith("6.04 ");
    assertThat(payout(calculate("2026-Q2").path("payouts"), "rep-a")).startsWith("6.05 ");
  }

  @Test
  void retroAsMarginal() {
    testRoute("PUT", "/bugs", "{\"bugs\":[\"retro-as-marginal\"]}");
    assertThat(send("GET", "/__test__/bugs", null).body()).contains("\"bugs\":[\"retro-as-marginal\"]");
    assertThat(payout(calculate("2026-Q1").path("payouts"), "rep-c")).startsWith("22500.00 ");
    reset("default");
    assertThat(payout(calculate("2026-Q1").path("payouts"), "rep-c")).startsWith("36000.00 ");
  }

  @Test
  void closedPeriodEditable() {
    reset("closed");
    ok(createDeal("10.00", "2026-01-10", "rep-a 100.00", "closed-period-editable"));
    assertThat(code(createDeal("10.00", "2026-01-10", "rep-a 100.00"))).isEqualTo("PERIOD_CLOSED");
  }

  @Test
  void slow() {
    long start = System.nanoTime();
    gql("{ health }", "slow");
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofSeconds(3));
  }

  @Test
  void signInIsRequired() {
    String query = "{\"query\":\"{ health }\"}";
    var refused = send("POST", "/graphql", query);
    assertThat(refused.statusCode()).isEqualTo(401);
    assertThat(refused.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(it -> assertThat(it).startsWith("Basic"));
    var fromWeb = send("POST", "/graphql", query, "X-Requested-With", "XMLHttpRequest", "Authorization", "Basic d3Jvbmc6d3Jvbmc=");
    assertThat(fromWeb.statusCode()).isEqualTo(401);
    assertThat(fromWeb.headers().firstValue("WWW-Authenticate")).isEmpty();
    assertThat(send("POST", "/%67raphql", query).statusCode()).isEqualTo(401);
    assertThat(send("POST", "/ws", "<x/>").statusCode()).isEqualTo(401);
    assertThat(send("GET", "/reports/job-x/file", null).statusCode()).isEqualTo(401);
  }

  @Test
  void healthAndTheSoapContractArePublic() {
    assertThat(send("GET", "/health/live", null).body()).isEqualTo("{\"status\":\"ok\"}");
    assertThat(send("GET", "/health/ready", null).body()).isEqualTo("{\"status\":\"ok\"}");
    assertThat(send("GET", "/ws/reports.wsdl", null).statusCode()).isEqualTo(200);
    assertThat(send("GET", "/ws/reports-types.xsd", null).statusCode()).isEqualTo(200);
  }
}
