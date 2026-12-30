package demo.reports.support;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;

/** Stops the app before it touches a database when its settings are unsafe. */
public class StartupCheck implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {
  @Override
  public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
    Environment env = event.getEnvironment();
    if (env.getProperty("demo.test-mode", Boolean.class, false) && env.getProperty("demo.app-env", "").strip().equalsIgnoreCase("production")) {
      throw new IllegalStateException("TEST_MODE=true is not allowed with APP_ENV=production");
    }
    for (String name : new String[] {"user", "password"}) {
      if (env.getProperty("demo.api-" + name, "").isBlank()) throw new IllegalStateException("API_" + name.toUpperCase() + " is required");
    }
  }
}
