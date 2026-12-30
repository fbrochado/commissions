package demo.reports.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The data every test starts from; SPEC.md lists it. */
@Service
public class Seeds {
  public enum Seed { EMPTY, DEFAULT, CLOSED }

  private static final Instant BEFORE = Instant.parse("2026-01-01T00:00:00Z");

  private final JdbcClient jdbc;
  private final Periods periods;
  private final DealService deals;
  private final Calculations calculations;

  Seeds(JdbcClient jdbc, Periods periods, DealService deals, Calculations calculations) {
    this.jdbc = jdbc;
    this.periods = periods;
    this.deals = deals;
    this.calculations = calculations;
  }

  /** Deletes everything in PostgreSQL, then loads the seed. Only for the test routes. */
  @Transactional
  public void reset(Seed seed) {
    // TRUNCATE, because the ledger refuses DELETE.
    jdbc.sql("""
        TRUNCATE rep, plan, plan_version, tier, plan_assignment, period, quota, deal, deal_split, calculation_run,
          ledger_entry, payout, report_job, outbox RESTART IDENTITY
        """).update();
    load(seed);
  }

  /** A new database would have no reps or periods, and no API creates them. */
  @Transactional
  public void loadIfNew(Seed seed) {
    if (periods.all().isEmpty()) load(seed);
  }

  private void load(Seed seed) {
    jdbc.sql("""
        INSERT INTO rep (id, name, email) VALUES
          ('rep-a', 'Alice Park', 'alice@example.test'), ('rep-b', 'Bruno Diaz', 'bruno@example.test'), ('rep-c', 'Carla Ruiz', 'carla@example.test');
        INSERT INTO plan (id, name) VALUES ('plan-standard', 'Standard'), ('plan-retro', 'Retroactive');
        INSERT INTO plan_version (id, plan_id, mode, effective_from) VALUES
          ('plan-standard-v1', 'plan-standard', 'MARGINAL', '2026-01-01'), ('plan-retro-v1', 'plan-retro', 'RETROACTIVE', '2026-01-01');
        INSERT INTO tier (plan_version_id, position, up_to_cents, rate_bp)
          SELECT v.id, t.position, t.up_to, t.rate FROM plan_version v,
            (VALUES (1, 20000000, 600), (2, 25000000, 900), (3, NULL, 1200)) AS t (position, up_to, rate);
        INSERT INTO plan_assignment (rep_id, plan_id, effective_from) VALUES
          ('rep-a', 'plan-standard', '2026-01-01'), ('rep-b', 'plan-standard', '2026-01-01'), ('rep-c', 'plan-retro', '2026-01-01');
        """).update();
    jdbc.sql("""
        INSERT INTO period (id, name, starts_on, ends_on, changed_at) VALUES
          ('2026-Q1', 'Q1 2026', '2026-01-01', '2026-03-31', :at), ('2026-Q2', 'Q2 2026', '2026-04-01', '2026-06-30', :at),
          ('2026-Q3', 'Q3 2026', '2026-07-01', '2026-09-30', :at)
        """).param("at", Sql.ts(BEFORE)).update();
    jdbc.sql("INSERT INTO quota (rep_id, period_id, amount_cents) SELECT r.id, p.id, 25000000 FROM rep r, period p").update();
    if (seed == Seed.EMPTY) return;
    deal("deal-1", "Northwind", 18_000_000, "2026-01-20", new DealService.NewSplit("rep-a", 10_000));
    deal("deal-2", "Contoso", 10_000_000, "2026-02-10", new DealService.NewSplit("rep-a", 6_000), new DealService.NewSplit("rep-b", 4_000));
    deal("deal-3", "Fabrikam", 6_000_000, "2026-03-05", new DealService.NewSplit("rep-a", 10_000));
    deal("deal-4", "Tailspin", 30_000_000, "2026-03-12", new DealService.NewSplit("rep-c", 10_000));
    // So the first calculation happens exactly at the time on the clock.
    jdbc.sql("UPDATE period SET changed_at = :at").param("at", Sql.ts(BEFORE)).update();
    if (seed == Seed.CLOSED) {
      calculations.calculate("2026-Q1");
      calculations.close("2026-Q1");
    }
    jdbc.sql("UPDATE outbox SET event_id = 'event-seed-' || id").update();
  }

  private void deal(String id, String customer, long amountCents, String closedOn, DealService.NewSplit... splits) {
    deals.create(id, customer, amountCents, LocalDate.parse(closedOn), List.of(splits));
  }
}
