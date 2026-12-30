package demo.reports.graphql;

import demo.reports.domain.Calculations;
import demo.reports.domain.DealService;
import demo.reports.domain.Period;
import demo.reports.domain.ReportJobs;
import demo.reports.domain.ReportType;
import demo.reports.support.DomainException;
import java.time.LocalDate;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.stereotype.Controller;

@Controller
class Mutations {
  record SplitInput(String repId, Long share) {}

  record CreateDealInput(String customer, Long amount, LocalDate closedOn, List<SplitInput> splits, String idempotencyKey) {}

  record DealPayload(Views.DealView deal, List<Views.ErrorView> errors) {}

  record RunPayload(Views.RunView run, List<Views.ErrorView> errors) {}

  record PeriodPayload(Period period, List<Views.ErrorView> errors) {}

  record EntryPayload(Views.EntryView entry, List<Views.ErrorView> errors) {}

  record JobPayload(Views.JobView job, List<Views.ErrorView> errors) {}

  private final DealService deals;
  private final Calculations calculations;
  private final ReportJobs jobs;
  private final Views views;

  Mutations(DealService deals, Calculations calculations, ReportJobs jobs, Views views) {
    this.deals = deals;
    this.calculations = calculations;
    this.jobs = jobs;
    this.views = views;
  }

  @MutationMapping
  DealPayload createDeal(@Argument CreateDealInput input) {
    return answer(DealPayload::new, () -> views.deal(deals.create(input.customer(), input.amount(), input.closedOn(),
        input.splits().stream().map(split -> new DealService.NewSplit(split.repId(), split.share())).toList(), input.idempotencyKey())));
  }

  @MutationMapping
  DealPayload cancelDeal(@Argument String id) {
    return answer(DealPayload::new, () -> views.deal(deals.cancel(id)));
  }

  @MutationMapping
  RunPayload calculatePeriod(@Argument String periodId) {
    return answer(RunPayload::new, () -> views.run(calculations.calculate(periodId)));
  }

  @MutationMapping
  PeriodPayload closePeriod(@Argument String periodId) {
    return answer(PeriodPayload::new, () -> calculations.close(periodId));
  }

  @MutationMapping
  EntryPayload addAdjustment(@Argument String periodId, @Argument String repId, @Argument Long amount, @Argument String reason) {
    return answer(EntryPayload::new, () -> views.entries(List.of(calculations.adjust(periodId, repId, amount, reason))).getFirst());
  }

  @MutationMapping
  JobPayload requestReport(@Argument ReportType type, @Argument String periodId, @Argument String repId, @Argument String idempotencyKey) {
    return answer(JobPayload::new, () -> views.job(jobs.request(type, periodId, repId, idempotencyKey)));
  }

  /** A broken rule is an answer, not a failure. */
  private static <T, P> P answer(BiFunction<T, List<Views.ErrorView>, P> payload, Supplier<T> action) {
    try {
      return payload.apply(action.get(), List.of());
    } catch (DomainException e) {
      return payload.apply(null, Views.ErrorView.of(e));
    }
  }
}
