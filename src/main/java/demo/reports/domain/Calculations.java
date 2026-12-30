package demo.reports.domain;

import demo.reports.calc.Commission;
import demo.reports.calc.Decimals;
import demo.reports.support.Bugs;
import demo.reports.support.DomainException;
import demo.reports.support.DomainException.Code;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Calculates and closes periods, and posts adjustments. */
@Service
public class Calculations {
  private final JdbcClient jdbc;
  private final Periods periods;
  private final Reps reps;
  private final Plans plans;
  private final Deals deals;
  private final Runs runs;
  private final Ledger ledger;
  private final Outbox outbox;
  private final Bugs bugs;

  Calculations(JdbcClient jdbc, Periods periods, Reps reps, Plans plans, Deals deals, Runs runs, Ledger ledger, Outbox outbox, Bugs bugs) {
    this.jdbc = jdbc;
    this.periods = periods;
    this.reps = reps;
    this.plans = plans;
    this.deals = deals;
    this.runs = runs;
    this.ledger = ledger;
    this.outbox = outbox;
    this.bugs = bugs;
  }

  static Commission.Faults faults(Bugs bugs) {
    return new Commission.Faults(bugs.isOn(Bugs.ROUND_HALF_EVEN), bugs.isOn(Bugs.RETRO_AS_MARGINAL));
  }

  @Transactional
  public Run calculate(String periodId) {
    List<Period> all = periods.lockAll();
    Period period = open(all, periodId);
    int index = all.indexOf(period);
    Run before = runs.latest(periodId).orElse(null);
    List<Deal> booked = deals.booked(periodId);
    Plans.Book book = plans.book();
    Map<String, Long> quotas = quotas(periodId);
    Map<String, Long> clawbacks = ledger.totals(periodId, LedgerEntry.Type.CLAWBACK);
    Map<String, Long> adjustments = ledger.totals(periodId, LedgerEntry.Type.ADJUSTMENT);
    Map<String, Long> carriedIn = index == 0 ? Map.of() : carriedOut(runs.latest(all.get(index - 1).id()).orElse(null));

    List<Run.Payout> payouts = new ArrayList<>();
    Map<String, List<Commission.Line>> lines = new TreeMap<>();
    for (Rep rep : reps.all()) {
      String id = rep.id();
      List<Commission.Credit> credits = booked.stream()
          .filter(deal -> deal.splits().stream().anyMatch(split -> split.repId().equals(id)))
          .map(deal -> new Commission.Credit(deal.id(), deal.closedOn(), DealService.creditOf(deal, id), book.inForce(id, deal.closedOn())
              .orElseThrow(() -> new IllegalStateException("No plan for " + id + " on " + deal.closedOn()))))
          .toList();
      boolean owed = quotas.containsKey(id) || clawbacks.containsKey(id) || adjustments.containsKey(id) || carriedIn.containsKey(id);
      if (credits.isEmpty() && !owed) continue;
      List<Commission.Line> repLines = Commission.lines(credits, faults(bugs));
      lines.put(id, repLines);
      long credited = credits.stream().mapToLong(Commission.Credit::cents).reduce(0, Math::addExact);
      payouts.add(payout(id, credited, quotas.getOrDefault(id, 0L), Commission.total(repLines), clawbacks.getOrDefault(id, 0L),
          adjustments.getOrDefault(id, 0L), carriedIn.getOrDefault(id, 0L)));
    }

    Instant at = periods.nextRunAt(period);
    Run run = new Run(Ids.next("run"), periodId, at, payouts);
    runs.insert(run);
    lines.forEach((rep, repLines) -> repLines.forEach(line -> ledger.commission(run.id(), periodId, rep, line, at)));
    long payable = payouts.stream().mapToLong(Run.Payout::payableCents).reduce(0, Math::addExact);
    outbox.add("PERIOD_CALCULATED", run.id(), periodId, Map.of("payableCents", payable));
    // The next period carried in the old balance, so its own run is out of date.
    if (index + 1 < all.size() && !carriedOut(before).equals(carriedOut(run)) && runs.latest(all.get(index + 1).id()).isPresent()) {
      periods.touch(all.get(index + 1).id());
    }
    return run;
  }

  @Transactional
  public Period close(String periodId) {
    List<Period> all = periods.lockAll();
    Period period = open(all, periodId);
    all.stream().filter(it -> it.startsOn().isBefore(period.startsOn()) && !it.closed()).findFirst().ifPresent(earlier -> {
      throw new DomainException(Code.PERIOD_ORDER, "Close " + earlier.name() + " first", "periodId");
    });
    Run run = runs.latest(periodId).filter(it -> it.createdAt().isAfter(period.changedAt()))
        .orElseThrow(() -> new DomainException(Code.NOT_CALCULATED, period.name() + " needs a calculation newer than its last change", "periodId"));
    periods.close(periodId);
    outbox.add("PERIOD_CLOSED", periodId, periodId, Map.of("runId", run.id()));
    return periods.get(periodId);
  }

  @Transactional
  public LedgerEntry adjust(String periodId, String repId, long amountCents, String reason) {
    String why = Text.clean(reason, "reason", 500);
    if (amountCents == 0 || Math.abs(amountCents) > DealService.MAX_CENTS) {
      throw DomainException.validation("amount", "Must not be zero, and at most " + Decimals.format(DealService.MAX_CENTS) + " either way");
    }
    open(periods.lockAll(), periodId);
    reps.require(repId, "repId");
    LedgerEntry entry = ledger.post(LedgerEntry.Type.ADJUSTMENT, repId, periodId, null, amountCents, why, periods.touch(periodId));
    outbox.add("ADJUSTMENT_ADDED", entry.id(), periodId, Map.of("repId", repId, "amountCents", amountCents));
    return entry;
  }

  private static Run.Payout payout(String rep, long credited, long quota, long commission, long clawback, long adjustment, long carriedIn) {
    long balance = commission + clawback + adjustment + carriedIn;
    return new Run.Payout(rep, credited, quota, commission, clawback, adjustment, carriedIn, Math.max(balance, 0), Math.min(balance, 0));
  }

  private static Period open(List<Period> all, String id) {
    Period period = Periods.require(all, id);
    if (period.closed()) throw new DomainException(Code.PERIOD_CLOSED, period.name() + " is closed", "periodId");
    return period;
  }

  /** Negative balances only. */
  private static Map<String, Long> carriedOut(Run run) {
    return run == null ? Map.of() : run.payouts().stream().filter(payout -> payout.carriedOutCents() < 0)
        .collect(Collectors.toMap(Run.Payout::repId, Run.Payout::carriedOutCents));
  }

  private Map<String, Long> quotas(String periodId) {
    return jdbc.sql("SELECT rep_id, amount_cents FROM quota WHERE period_id = :id").param("id", periodId)
        .query((rs, row) -> Map.entry(rs.getString("rep_id"), rs.getLong("amount_cents"))).list().stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }
}
