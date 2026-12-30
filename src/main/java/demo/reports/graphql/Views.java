package demo.reports.graphql;

import demo.reports.calc.Commission;
import demo.reports.calc.Decimals;
import demo.reports.domain.Deal;
import demo.reports.domain.Deals;
import demo.reports.domain.JobStatus;
import demo.reports.domain.LedgerEntry;
import demo.reports.domain.Period;
import demo.reports.domain.Periods;
import demo.reports.domain.Plan;
import demo.reports.domain.Rep;
import demo.reports.domain.ReportFiles;
import demo.reports.domain.ReportJob;
import demo.reports.domain.ReportType;
import demo.reports.domain.Reps;
import demo.reports.domain.Run;
import demo.reports.support.DomainException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Turns domain records into the contract's types. */
@Component
class Views {
  record SplitView(Rep rep, long share, long credit) {}

  record DealView(String id, String customer, long amount, LocalDate closedOn, Period period, Deal.Status status, Instant cancelledAt, List<SplitView> splits) {}

  record TierView(int position, Long upTo, long rate) {}

  record VersionView(String id, Commission.Mode mode, LocalDate effectiveFrom, LocalDate effectiveTo, List<TierView> tiers) {}

  record PlanView(String id, String name, List<VersionView> versions) {}

  record EntryView(String id, LedgerEntry.Type type, Rep rep, Period period, DealView deal, long amount, String reason, Instant createdAt) {}

  record PayoutView(Rep rep, Period period, long credited, long quota, long attainment, long commission, long clawbacks, long adjustments,
      long carriedIn, long payable, long carriedOut) {}

  record RunView(String id, Period period, Instant createdAt, List<PayoutView> payouts) {}

  record JobView(String id, ReportType type, Period period, Rep rep, JobStatus status, Instant requestedAt, Instant completedAt, String error,
      String fileName, String contentHash) {}

  record ErrorView(DomainException.Code code, String message, String field) {
    static List<ErrorView> of(DomainException e) {
      return List.of(new ErrorView(e.code(), e.getMessage(), e.field()));
    }
  }

  private final Reps reps;
  private final Periods periods;
  private final Deals deals;
  private final ObjectProvider<ReportFiles> files;

  Views(Reps reps, Periods periods, Deals deals, ObjectProvider<ReportFiles> files) {
    this.reps = reps;
    this.periods = periods;
    this.deals = deals;
    this.files = files;
  }

  static PlanView plan(Plan plan) {
    return new PlanView(plan.id(), plan.name(), plan.versions().stream().map(version -> new VersionView(version.rules().id(), version.rules().mode(),
        version.effectiveFrom(), version.effectiveTo(), version.rules().tiers().stream()
            .map(tier -> new TierView(tier.position(), tier.upToCents(), tier.rateBp())).toList())).toList());
  }

  List<DealView> deals(List<Deal> rows) {
    Map<String, Rep> rep = repsById();
    Map<String, Period> period = periodsById();
    return rows.stream().map(deal -> new DealView(deal.id(), deal.customer(), deal.amountCents(), deal.closedOn(), period.get(deal.periodId()),
        deal.status(), deal.cancelledAt(), deal.splits().stream()
            .map(split -> new SplitView(rep.get(split.repId()), split.shareBp(), split.creditCents())).toList())).toList();
  }

  DealView deal(Deal row) {
    return deals(List.of(row)).getFirst();
  }

  List<EntryView> entries(List<LedgerEntry> rows) {
    Map<String, Rep> rep = repsById();
    Map<String, Period> period = periodsById();
    Map<String, DealView> known = new HashMap<>();
    return rows.stream().map(entry -> new EntryView(entry.id(), entry.type(), rep.get(entry.repId()), period.get(entry.periodId()),
        entry.dealId() == null ? null : known.computeIfAbsent(entry.dealId(), id -> deal(deals.find(id).orElseThrow())),
        entry.amountCents(), entry.reason(), entry.createdAt())).toList();
  }

  RunView run(Run run) {
    Map<String, Rep> rep = repsById();
    Period period = periodsById().get(run.periodId());
    return new RunView(run.id(), period, run.createdAt(), run.payouts().stream().map(it -> new PayoutView(rep.get(it.repId()), period,
        it.creditedCents(), it.quotaCents(), Decimals.percentBp(it.creditedCents(), it.quotaCents()), it.commissionCents(), it.clawbackCents(),
        it.adjustmentCents(), it.carriedInCents(), it.payableCents(), it.carriedOutCents())).toList());
  }

  List<JobView> jobs(List<ReportJob> rows) {
    Map<String, Rep> rep = repsById();
    Map<String, Period> period = periodsById();
    return rows.stream().map(job -> {
      Optional<ReportFiles.FileInfo> file = job.snapshotId() == null ? Optional.empty()
          : files.stream().findFirst().flatMap(it -> it.find(job.snapshotId()));
      return new JobView(job.id(), job.type(), period.get(job.periodId()), job.repId() == null ? null : rep.get(job.repId()), job.status(),
          job.requestedAt(), job.completedAt(), job.error(), file.map(ReportFiles.FileInfo::fileName).orElse(null),
          file.map(ReportFiles.FileInfo::sha256).orElse(null));
    }).toList();
  }

  JobView job(ReportJob row) {
    return jobs(List.of(row)).getFirst();
  }

  private Map<String, Rep> repsById() {
    return reps.all().stream().collect(Collectors.toMap(Rep::id, Function.identity()));
  }

  private Map<String, Period> periodsById() {
    return periods.all().stream().collect(Collectors.toMap(Period::id, Function.identity()));
  }
}
