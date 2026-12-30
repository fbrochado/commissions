package demo.reports.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import demo.reports.support.ApiTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

class GraphqlTest extends ApiTest {
  @BeforeEach
  void start() {
    reset("default");
  }

  @Test
  void answersEveryFieldOfTheReferenceData() {
    JsonNode data = answer("""
        { health reps { id name email }
          plans { id name versions { id mode effectiveFrom effectiveTo tiers { position upTo rate } } }
          periods { id name startsOn endsOn status closedAt } }""").path("data");
    assertThat(data.path("health").asString()).isEqualTo("ok");
    assertThat(data.path("reps").toString()).startsWith("[{\"id\":\"rep-a\",\"name\":\"Alice Park\",\"email\":\"alice@example.test\"}");
    assertThat(data.path("plans").path(1).toString()).isEqualTo("{\"id\":\"plan-standard\",\"name\":\"Standard\",\"versions\":[{\"id\":\"plan-standard-v1\","
        + "\"mode\":\"MARGINAL\",\"effectiveFrom\":\"2026-01-01\",\"effectiveTo\":null,\"tiers\":[{\"position\":1,\"upTo\":\"200000.00\",\"rate\":\"6.00\"},"
        + "{\"position\":2,\"upTo\":\"250000.00\",\"rate\":\"9.00\"},{\"position\":3,\"upTo\":null,\"rate\":\"12.00\"}]}]}");
    assertThat(data.path("periods").path(0).toString()).isEqualTo(
        "{\"id\":\"2026-Q1\",\"name\":\"Q1 2026\",\"startsOn\":\"2026-01-01\",\"endsOn\":\"2026-03-31\",\"status\":\"OPEN\",\"closedAt\":null}");
  }

  @Test
  void pagesThroughDeals() {
    JsonNode first = gql("{ deals(first: 3) { totalCount pageInfo { hasNextPage endCursor } edges { cursor node { id amount period { id } splits { rep { name } share credit } } } } }");
    assertThat(first.path("totalCount").asInt()).isEqualTo(4);
    assertThat(first.path("pageInfo").path("hasNextPage").asBoolean()).isTrue();
    assertThat(first.path("edges").size()).isEqualTo(3);
    assertThat(first.path("edges").path(1).path("node").path("splits").toString())
        .isEqualTo("[{\"rep\":{\"name\":\"Alice Park\"},\"share\":\"60.00\",\"credit\":\"60000.00\"},{\"rep\":{\"name\":\"Bruno Diaz\"},\"share\":\"40.00\",\"credit\":\"40000.00\"}]");
    JsonNode second = gql("{ deals(first: 3, after: \"" + first.path("pageInfo").path("endCursor").asString() + "\") { pageInfo { hasNextPage } edges { node { id } } } }");
    assertThat(second.toString()).isEqualTo("{\"pageInfo\":{\"hasNextPage\":false},\"edges\":[{\"node\":{\"id\":\"deal-4\"}}]}");
  }

  @Test
  void filtersDeals() {
    ok(cancel("deal-3"));
    assertThat(gql("{ deals(filter: { repId: \"rep-a\", status: BOOKED }) { totalCount } }").path("totalCount").asInt()).isEqualTo(2);
    assertThat(gql("{ deals(filter: { status: CANCELLED }) { edges { node { id cancelledAt } } } }").path("edges").toString())
        .isEqualTo("[{\"node\":{\"id\":\"deal-3\",\"cancelledAt\":\"2026-04-05T12:00:00Z\"}}]");
    assertThat(gql("{ deals(filter: { periodId: \"2026-Q2\" }) { totalCount } }").path("totalCount").asInt()).isZero();
  }

  @Test
  void missingThings() {
    assertThat(gql("{ deal(id: \"nope\") { id } }").isNull()).isTrue();
    assertThat(gql("{ reportJob(id: \"nope\") { id } }").isNull()).isTrue();
    assertThat(gql("{ latestRun(periodId: \"2026-Q1\") { id } }").isNull()).isTrue();
    assertThat(payouts("2026-Q1").isEmpty()).isTrue();
    assertThat(topLevelCode("{ payouts(periodId: \"2030-Q1\") { payable } }")).isEqualTo("NOT_FOUND");
    assertThat(topLevelCode("{ deals(after: \"bm9wZQ\") { totalCount } }")).isEqualTo("VALIDATION");
    assertThat(topLevelCode("{ deals(first: 0) { totalCount } }")).isEqualTo("VALIDATION");
  }

  @Test
  void splitsADealWithoutLosingACent() {
    JsonNode deal = ok(createDeal("100.00", "2026-04-10", "rep-a 33.34, rep-b 33.33, rep-c 33.33")).path("deal");
    assertThat(deal.path("period").path("id").asString()).isEqualTo("2026-Q2");
    assertThat(deal.path("splits").toString()).isEqualTo("[{\"rep\":{\"id\":\"rep-a\"},\"share\":\"33.34\",\"credit\":\"33.34\"},"
        + "{\"rep\":{\"id\":\"rep-b\"},\"share\":\"33.33\",\"credit\":\"33.33\"},{\"rep\":{\"id\":\"rep-c\"},\"share\":\"33.33\",\"credit\":\"33.33\"}]");
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "0.00 | 2026-04-10 | rep-a 100.00 | VALIDATION | amount",
      "-5.00 | 2026-04-10 | rep-a 100.00 | VALIDATION | amount",
      "10000000000.00 | 2026-04-10 | rep-a 100.00 | VALIDATION | amount",
      "5.00 | 2025-12-31 | rep-a 100.00 | VALIDATION | closedOn",
      "5.00 | 2026-04-10 | '' | VALIDATION | splits",
      "5.00 | 2026-04-10 | rep-a 99.99 | VALIDATION | splits",
      "5.00 | 2026-04-10 | rep-a 50.00, rep-a 50.00 | VALIDATION | splits",
      "5.00 | 2026-04-10 | rep-a 100.00, rep-b 0.00 | VALIDATION | splits",
      "5.00 | 2026-04-10 | rep-x 100.00 | NOT_FOUND | splits"})
  void refusesBadDeals(String amount, String closedOn, String splits, String code, String field) {
    JsonNode payload = createDeal(amount, closedOn, splits);
    assertThat(code(payload)).isEqualTo(code);
    assertThat(payload.path("errors").path(0).path("field").asString()).isEqualTo(field);
    assertThat(payload.path("deal").isNull()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"5", "5.0", "\"5\"", "\"5.001\"", "\"five\""})
  void moneyIsTextWithTwoPlaces(String amount) {
    JsonNode answer = answer("mutation { addAdjustment(periodId: \"2026-Q1\", repId: \"rep-a\", amount: " + amount + ", reason: \"x\") { errors { code } } }");
    assertThat(answer.path("errors").path(0).path("message").asString()).contains("Not a valid Money");
  }

  @Test
  void adjustmentsNeedAReasonAndAnAmount() {
    assertThat(code(gql("mutation { addAdjustment(periodId: \"2026-Q1\", repId: \"rep-a\", amount: \"1.00\", reason: \" \") { errors { code } } }"))).isEqualTo("VALIDATION");
    assertThat(code(gql("mutation { addAdjustment(periodId: \"2026-Q1\", repId: \"rep-a\", amount: \"0.00\", reason: \"x\") { errors { code } } }"))).isEqualTo("VALIDATION");
    JsonNode entry = ok(gql("mutation { addAdjustment(periodId: \"2026-Q1\", repId: \"rep-a\", amount: \"-10.50\", reason: \" Late fee \") "
        + "{ entry { type amount reason createdAt deal { id } period { id } rep { id } } errors { code } } }")).path("entry");
    assertThat(entry.toString()).isEqualTo("{\"type\":\"ADJUSTMENT\",\"amount\":\"-10.50\",\"reason\":\"Late fee\",\"createdAt\":\"2026-04-05T12:00:00Z\","
        + "\"deal\":null,\"period\":{\"id\":\"2026-Q1\"},\"rep\":{\"id\":\"rep-a\"}}");
  }

  @Test
  void requestsAReport() {
    calculate("2026-Q1");
    String request = "mutation { requestReport(type: PAYOUT_SUMMARY, periodId: \"2026-Q1\", idempotencyKey: \"k\") { job { id type rep { id } period { id } requestedAt } errors { code field } } }";
    JsonNode job = ok(gql(request)).path("job");
    assertThat(ok(gql(request)).path("job")).isEqualTo(job);
    assertThat(gql("{ reportJobs(periodId: \"2026-Q1\") { id } }").path(0).path("id")).isEqualTo(job.path("id"));
    assertThat(gql("{ reportJob(id: \"" + job.path("id").asString() + "\") { type } }").path("type").asString()).isEqualTo("PAYOUT_SUMMARY");
  }

  private String topLevelCode(String query) {
    return answer(query).path("errors").path(0).path("extensions").path("code").asString();
  }
}
