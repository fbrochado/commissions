package demo.reports.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** The app without TEST_MODE. */
@TestPropertySource(properties = "demo.test-mode=false")
class ProductionModeTest extends ApiTest {
  @Autowired
  private AppClock clock;
  @Autowired
  private Bugs bugs;

  @ParameterizedTest
  @CsvSource({"POST,/reset", "PUT,/clock", "GET,/bugs", "PUT,/bugs", "POST,/worker"})
  void theTestRoutesAreAbsent(String method, String path) {
    assertThat(send(method, "/__test__" + path, method.equals("GET") ? null : "{}").statusCode()).isEqualTo(404);
  }

  @Test
  void bugsStayOffAndTheClockIsReal() {
    long start = System.nanoTime();
    gql("{ health }", "slow");
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    bugs.set(List.of(Bugs.SLOW));
    assertThat(bugs.isOn(Bugs.SLOW)).isFalse();
    assertThat(Duration.between(clock.now(), Instant.now()).abs()).isLessThan(Duration.ofMinutes(1));
  }
}
