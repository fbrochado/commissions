package demo.reports.jobs;

import demo.reports.support.TestResettable;
import org.springframework.boot.ApplicationArguments;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Runs the report worker and the outbox relay while the app is up. */
@Component
class BackgroundWork implements SmartLifecycle, TestResettable {
  private final ReportStore store;
  private final WorkLoop reports;
  private final WorkLoop relay;
  private final boolean autoStart;

  BackgroundWork(Worker worker, OutboxRelay outbox, ReportStore store, ApplicationArguments arguments) {
    this.store = store;
    this.reports = new WorkLoop("report-worker", worker::runOnce);
    this.relay = new WorkLoop("outbox-relay", outbox::runOnce);
    this.autoStart = !arguments.containsOption(RebuildAudit.OPTION);
  }

  @Override public void start() {
    store.seedTemplates();
    reports.start();
    relay.start();
  }

  @Override public void stop() {
    reports.stop();
    relay.stop();
  }

  @Override public boolean isRunning() { return reports.isRunning(); }

  @Override public boolean isAutoStartup() { return autoStart; }

  @Override public void pause() {
    reports.pause();
    relay.pause();
  }

  @Override public void clear() { store.clear(); }

  @Override public void resume() {
    reports.resume();
    relay.resume();
  }
}
