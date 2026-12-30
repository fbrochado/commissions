package demo.reports;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** An exception from main makes Java exit with code 1. */
class StartupTest {
  @Test
  void refusesTestModeInProduction() {
    assertThatThrownBy(() -> App.start("--TEST_MODE=true", "--APP_ENV=production", "--API_USER=u", "--API_PASSWORD=p"))
        .hasMessageContaining("TEST_MODE=true is not allowed");
  }

  @Test
  void needsCredentials() {
    assertThatThrownBy(() -> App.start("--API_USER=u", "--API_PASSWORD=")).hasMessageContaining("API_PASSWORD is required");
    assertThatThrownBy(() -> App.start("--API_USER=", "--API_PASSWORD=p")).hasMessageContaining("API_USER is required");
  }
}
