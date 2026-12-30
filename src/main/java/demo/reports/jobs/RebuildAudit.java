package demo.reports.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/** `java -jar app.jar --rebuild-audit --server.port=0` recreates auditEvents from the outbox and exits. */
@Component
class RebuildAudit implements ApplicationRunner {
  static final String OPTION = "rebuild-audit";
  private static final Logger LOG = LoggerFactory.getLogger(RebuildAudit.class);

  private final OutboxRelay relay;
  private final ConfigurableApplicationContext context;

  RebuildAudit(OutboxRelay relay, ConfigurableApplicationContext context) {
    this.relay = relay;
    this.context = context;
  }

  @Override public void run(ApplicationArguments arguments) {
    if (!arguments.containsOption(OPTION)) return;
    LOG.info("Audit feed rebuilt with {} events", relay.rebuild());
    System.exit(SpringApplication.exit(context));
  }
}
