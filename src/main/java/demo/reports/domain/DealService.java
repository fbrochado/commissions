package demo.reports.domain;

import demo.reports.calc.Commission;
import demo.reports.calc.Decimals;
import demo.reports.calc.Splits;
import demo.reports.support.AppClock;
import demo.reports.support.Bugs;
import demo.reports.support.DomainException;
import demo.reports.support.DomainException.Code;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DealService {
  /** Keeps every sum far inside a 64-bit integer. */
  public static final long MAX_CENTS = 999_999_999_999L;

  public record NewSplit(String repId, long shareBp) {}

  private static final Comparator<NewSplit> BY_REP = Comparator.comparing(NewSplit::repId);

  private final Periods periods;
  private final Reps reps;
  private final Plans plans;
  private final Deals deals;
  private final Runs runs;
  private final Ledger ledger;
  private final Outbox outbox;
  private final AppClock clock;
  private final Bugs bugs;

  DealService(Periods periods, Reps reps, Plans plans, Deals deals, Runs runs, Ledger ledger, Outbox outbox, AppClock clock, Bugs bugs) {
    this.periods = periods;
    this.reps = reps;
    this.plans = plans;
    this.deals = deals;
    this.runs = runs;
    this.ledger = ledger;
    this.outbox = outbox;
    this.clock = clock;
    this.bugs = bugs;
  }

  /** idempotencyKey can be null. The same key and values return the deal booked the first time, whatever became of it. */
  @Transactional
  public Deal create(String customer, long amountCents, LocalDate closedOn, List<NewSplit> splits, String idempotencyKey) {
    if (idempotencyKey != null) {
      Text.checkKey(idempotencyKey);
      // Waits for a first call that is still running, so its deal is visible to the lookup.
      periods.lockAll();
      Optional<Deal> earlier = deals.findByKey(idempotencyKey);
      if (earlier.isPresent()) return same(earlier.get(), customer, amountCents, closedOn, splits);
    }
    return book(Ids.next("deal"), customer, amountCents, closedOn, splits, idempotencyKey);
  }

  /** With a chosen id, for the seeds. */
  @Transactional
  public Deal create(String id, String customer, long amountCents, LocalDate closedOn, List<NewSplit> splits) {
    return book(id, customer, amountCents, closedOn, splits, null);
  }

  private Deal book(String id, String customer, long amountCents, LocalDate closedOn, List<NewSplit> splits, String idempotencyKey) {
    String name = Text.clean(customer, "customer", 200);
    if (amountCents < 1 || amountCents > MAX_CENTS) {
      throw DomainException.validation("amount", "Must be between 0.01 and " + Decimals.format(MAX_CENTS));
    }
    Map<String, Integer> shares = shares(splits);
    Period period = periods.lockAll().stream().filter(it -> !closedOn.isBefore(it.startsOn()) && !closedOn.isAfter(it.endsOn())).findFirst()
        .orElseThrow(() -> DomainException.validation("closedOn", "No period contains " + closedOn));
    if (period.closed() && !bugs.isOn(Bugs.CLOSED_PERIOD_EDITABLE)) {
      throw new DomainException(Code.PERIOD_CLOSED, period.name() + " is closed", "closedOn");
    }
    Plans.Book book = plans.book();
    for (String rep : shares.keySet()) {
      reps.require(rep, "splits");
      if (book.inForce(rep, closedOn).isEmpty()) throw DomainException.validation("splits", "Rep " + rep + " has no plan on " + closedOn);
    }
    List<Deal.Split> credits = Splits.credits(amountCents, shares).entrySet().stream()
        .map(credit -> new Deal.Split(credit.getKey(), shares.get(credit.getKey()), credit.getValue())).toList();
    Deal deal = new Deal(id, name, amountCents, closedOn, period.id(), Deal.Status.BOOKED, null, credits);
    deals.insert(deal, idempotencyKey);
    periods.touch(period.id());
    outbox.add("DEAL_CREATED", id, period.id(), Map.of("amountCents", amountCents));
    return deal;
  }

  private static Deal same(Deal deal, String customer, long amountCents, LocalDate closedOn, List<NewSplit> splits) {
    // Sorted, because the order of the reps means nothing.
    List<NewSplit> booked = deal.splits().stream().map(split -> new NewSplit(split.repId(), split.shareBp())).sorted(BY_REP).toList();
    if (deal.customer().equals(customer.strip()) && deal.amountCents() == amountCents && deal.closedOn().equals(closedOn)
        && booked.equals(splits.stream().sorted(BY_REP).toList())) return deal;
    throw DomainException.validation("idempotencyKey", "Already used for a different deal");
  }

  /** An open period only gets the mark; a closed one never changes, so the difference is posted to the oldest open period. */
  @Transactional
  public Deal cancel(String id) {
    List<Period> all = periods.lockAll();
    // Read after the lock, so two cancellations can't both see a booked deal.
    Deal deal = deals.find(id).orElseThrow(() -> DomainException.notFound("id", "Deal", id));
    if (deal.status() == Deal.Status.CANCELLED) throw new DomainException(Code.ALREADY_CANCELLED, "Deal " + id + " is already cancelled", "id");
    Period period = Periods.require(all, deal.periodId());
    Period target = period.closed()
        ? all.stream().filter(it -> !it.closed()).findFirst()
            .orElseThrow(() -> new DomainException(Code.PERIOD_CLOSED, "There is no open period to post the clawback to", "id"))
        : period;
    deals.cancel(id, clock.now());
    Instant changedAt = periods.touch(target.id());
    outbox.add("DEAL_CANCELLED", id, period.id(), Map.of("amountCents", deal.amountCents()));
    if (period.closed()) postClawbacks(deal, period, target, changedAt);
    return deals.find(id).orElseThrow();
  }

  private void postClawbacks(Deal deal, Period period, Period target, Instant at) {
    Run closing = runs.latest(period.id()).orElseThrow();
    List<Deal> remaining = deals.booked(period.id());
    Plans.Book book = plans.book();
    // Only these reps' credit changed.
    for (Deal.Split split : deal.splits()) {
      String rep = split.repId();
      long difference = bugs.isOn(Bugs.CLAWBACK_REVERSES_DEAL)
          ? -ledger.dealCommission(closing.id(), rep, deal.id())
          : recalculate(rep, remaining, closing, book) - ledger.creditedFor(period.id(), closing.id(), rep);
      if (difference == 0) continue;
      String reason = "Deal " + deal.id() + " (" + deal.customer() + ") cancelled after " + period.name() + " closed";
      LedgerEntry entry = ledger.post(LedgerEntry.Type.CLAWBACK, rep, target.id(), deal.id(), difference, reason, at);
      outbox.add("CLAWBACK_POSTED", entry.id(), target.id(), Map.of("repId", rep, "dealId", deal.id(), "amountCents", difference));
    }
  }

  /** The closed period's commission as if the cancelled deals had never existed, under the versions it closed with. */
  private long recalculate(String rep, List<Deal> remaining, Run closing, Plans.Book book) {
    Map<String, String> used = ledger.versionsUsed(closing.id(), rep);
    List<Commission.Credit> credits = remaining.stream().filter(deal -> used.containsKey(deal.id()))
        .map(deal -> new Commission.Credit(deal.id(), deal.closedOn(), creditOf(deal, rep), book.version(used.get(deal.id())))).toList();
    return Commission.total(Commission.lines(credits, Calculations.faults(bugs)));
  }

  static long creditOf(Deal deal, String rep) {
    return deal.splits().stream().filter(split -> split.repId().equals(rep)).mapToLong(Deal.Split::creditCents).sum();
  }

  private static Map<String, Integer> shares(List<NewSplit> splits) {
    if (splits.isEmpty()) throw DomainException.validation("splits", "Needs at least one rep");
    Map<String, Integer> shares = new LinkedHashMap<>();
    long total = 0;
    for (NewSplit split : splits) {
      if (split.shareBp() < 1 || split.shareBp() > 10_000) throw DomainException.validation("splits", "Each share must be between 0.01 and 100.00");
      if (shares.put(split.repId(), (int) split.shareBp()) != null) throw DomainException.validation("splits", "Rep " + split.repId() + " appears twice");
      total += split.shareBp();
    }
    if (total != 10_000) throw DomainException.validation("splits", "Shares must total 100.00, not " + Decimals.format(total));
    return shares;
  }
}
