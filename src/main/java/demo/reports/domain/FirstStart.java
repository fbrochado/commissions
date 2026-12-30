package demo.reports.domain;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Fills a new database before the server takes requests: example deals only in test mode. */
@Component
class FirstStart implements SmartInitializingSingleton {
  private final Seeds seeds;
  private final boolean testMode;

  FirstStart(Seeds seeds, @Value("${demo.test-mode:false}") boolean testMode) {
    this.seeds = seeds;
    this.testMode = testMode;
  }

  @Override
  public void afterSingletonsInstantiated() {
    seeds.loadIfNew(testMode ? Seeds.Seed.DEFAULT : Seeds.Seed.EMPTY);
  }
}
