package demo.reports.graphql;

import demo.reports.domain.Deal;
import demo.reports.domain.Deals;
import demo.reports.domain.Ledger;
import demo.reports.domain.Period;
import demo.reports.domain.Periods;
import demo.reports.domain.Plans;
import demo.reports.domain.Rep;
import demo.reports.domain.ReportJobs;
import demo.reports.domain.Reps;
import demo.reports.domain.Runs;
import demo.reports.support.DomainException;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.stereotype.Controller;

@Controller
class Queries {
  record DealFilter(String periodId, String repId, Deal.Status status) {}

  record DealEdge(String cursor, Views.DealView node) {}

  record PageInfo(boolean hasNextPage, String endCursor) {}

  record DealConnection(List<DealEdge> edges, PageInfo pageInfo, int totalCount) {}

  private final Reps reps;
  private final Plans plans;
  private final Periods periods;
  private final Deals deals;
  private final Runs runs;
  private final Ledger ledger;
  private final ReportJobs jobs;
  private final Views views;

  Queries(Reps reps, Plans plans, Periods periods, Deals deals, Runs runs, Ledger ledger, ReportJobs jobs, Views views) {
    this.reps = reps;
    this.plans = plans;
    this.periods = periods;
    this.deals = deals;
    this.runs = runs;
    this.ledger = ledger;
    this.jobs = jobs;
    this.views = views;
  }

  @QueryMapping
  String health() { return "ok"; }

  @QueryMapping
  List<Rep> reps() { return reps.all(); }

  @QueryMapping
  List<Views.PlanView> plans() { return plans.all().stream().map(Views::plan).toList(); }

  @QueryMapping
  List<Period> periods() { return periods.all(); }

  @QueryMapping
  Views.DealView deal(@Argument String id) { return deals.find(id).map(views::deal).orElse(null); }

  @QueryMapping
  DealConnection deals(@Argument DealFilter filter, @Argument Integer first, @Argument String after) {
    int size = pageSize(first);
    Deals.Filter where = filter == null ? Deals.Filter.ALL : new Deals.Filter(filter.periodId(), filter.repId(), filter.status());
    // One extra row tells whether there is a next page.
    List<Deal> rows = deals.list(where, after == null ? null : decode(after), size + 1);
    List<DealEdge> edges = views.deals(rows.subList(0, Math.min(size, rows.size()))).stream().map(deal -> new DealEdge(encode(deal), deal)).toList();
    return new DealConnection(edges, new PageInfo(rows.size() > size, edges.isEmpty() ? null : edges.getLast().cursor()), deals.count(where));
  }

  @QueryMapping
  Views.RunView latestRun(@Argument String periodId) {
    return runs.latest(periods.get(periodId).id()).map(views::run).orElse(null);
  }

  @QueryMapping
  List<Views.PayoutView> payouts(@Argument String periodId) {
    Views.RunView run = latestRun(periodId);
    return run == null ? List.of() : run.payouts();
  }

  @QueryMapping
  List<Views.EntryView> ledger(@Argument String periodId, @Argument String repId) {
    return views.entries(ledger.list(periods.get(periodId).id(), repId));
  }

  @QueryMapping
  Views.JobView reportJob(@Argument String id) {
    try {
      return views.job(jobs.get(id));
    } catch (DomainException e) {
      if (e.code() == DomainException.Code.NOT_FOUND) return null;
      throw e;
    }
  }

  @QueryMapping
  List<Views.JobView> reportJobs(@Argument String periodId, @Argument Integer first) {
    return views.jobs(jobs.list(periodId, pageSize(first)));
  }

  /** Queries have no errors field, so a refused one becomes a top-level error with the same code. */
  @GraphQlExceptionHandler
  GraphQLError refused(DomainException e, DataFetchingEnvironment env) {
    Map<String, Object> extensions = new LinkedHashMap<>();
    extensions.put("code", e.code().name());
    extensions.put("field", e.field());
    ErrorType type = e.code() == DomainException.Code.NOT_FOUND ? ErrorType.NOT_FOUND : ErrorType.BAD_REQUEST;
    return GraphqlErrorBuilder.newError(env).message("%s", e.getMessage()).errorType(type).extensions(extensions).build();
  }

  private static int pageSize(Integer first) {
    int size = first == null ? 20 : first;
    if (size < 1 || size > 100) throw DomainException.validation("first", "Must be between 1 and 100");
    return size;
  }

  private static String encode(Views.DealView deal) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString((deal.closedOn() + "|" + deal.id()).getBytes(StandardCharsets.UTF_8));
  }

  private static Deals.Position decode(String cursor) {
    try {
      String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", 2);
      if (parts[1].indexOf('\0') >= 0) throw new IllegalArgumentException("Not a cursor");
      return new Deals.Position(LocalDate.parse(parts[0]), parts[1]);
    } catch (RuntimeException e) {
      throw DomainException.validation("after", "Not a cursor from this list");
    }
  }
}
