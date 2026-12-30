package demo.reports;

import demo.reports.support.StartupCheck;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.mongodb.autoconfigure.MongoClientSettingsBuilderCustomizer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class App {
  public static void main(String[] args) {
    start(args);
  }

  static ConfigurableApplicationContext start(String... args) {
    SpringApplication app = new SpringApplication(App.class);
    app.addListeners(new StartupCheck());
    return app.run(args);
  }

  /** The default of 30 s would hold up the readiness check. */
  @Bean
  MongoClientSettingsBuilderCustomizer failFast() {
    return settings -> settings.applyToClusterSettings(cluster -> cluster.serverSelectionTimeout(5, TimeUnit.SECONDS));
  }
}
