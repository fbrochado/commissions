package demo.reports.domain;

import demo.reports.calc.Commission;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class Plans {
  private final JdbcClient jdbc;

  Plans(JdbcClient jdbc) { this.jdbc = jdbc; }

  private record TierRow(String versionId, Commission.Tier tier) {}

  private record VersionRow(String planId, Plan.Version version) {}

  record Assignment(String repId, String planId, LocalDate from, LocalDate to) {}

  public List<Plan> all() {
    Map<String, List<Commission.Tier>> tiers = jdbc.sql("SELECT plan_version_id, position, up_to_cents, rate_bp FROM tier ORDER BY position")
        .query((rs, row) -> new TierRow(rs.getString("plan_version_id"),
            new Commission.Tier(rs.getInt("position"), rs.getObject("up_to_cents", Long.class), rs.getInt("rate_bp")))).list().stream()
        .collect(Collectors.groupingBy(TierRow::versionId, Collectors.mapping(TierRow::tier, Collectors.toList())));
    Map<String, List<Plan.Version>> versions = jdbc
        .sql("SELECT id, plan_id, mode, effective_from, effective_to FROM plan_version ORDER BY effective_from, id COLLATE \"C\"")
        .query((rs, row) -> new VersionRow(rs.getString("plan_id"), new Plan.Version(
            rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class),
            new Commission.PlanVersion(rs.getString("id"), Commission.Mode.valueOf(rs.getString("mode")),
                tiers.getOrDefault(rs.getString("id"), List.of()))))).list().stream()
        .collect(Collectors.groupingBy(VersionRow::planId, Collectors.mapping(VersionRow::version, Collectors.toList())));
    return jdbc.sql("SELECT id, name FROM plan ORDER BY id COLLATE \"C\"")
        .query((rs, row) -> new Plan(rs.getString("id"), rs.getString("name"), versions.getOrDefault(rs.getString("id"), List.of()))).list();
  }

  /** Looks up which rules a rep is under on a day. */
  Book book() {
    return new Book(all(), jdbc.sql("SELECT rep_id, plan_id, effective_from, effective_to FROM plan_assignment ORDER BY effective_from DESC")
        .query((rs, row) -> new Assignment(rs.getString("rep_id"), rs.getString("plan_id"),
            rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class))).list());
  }

  record Book(List<Plan> plans, List<Assignment> assignments) {
    Optional<Commission.PlanVersion> inForce(String repId, LocalDate day) {
      return assignments.stream().filter(it -> it.repId().equals(repId) && covers(it.from(), it.to(), day)).findFirst()
          .flatMap(it -> plans.stream().filter(plan -> plan.id().equals(it.planId())).findFirst())
          // The latest start wins when versions overlap.
          .flatMap(plan -> plan.versions().reversed().stream()
              .filter(version -> covers(version.effectiveFrom(), version.effectiveTo(), day)).findFirst())
          .map(Plan.Version::rules);
    }

    Commission.PlanVersion version(String id) {
      return plans.stream().flatMap(plan -> plan.versions().stream()).map(Plan.Version::rules)
          .filter(rules -> rules.id().equals(id)).findFirst().orElseThrow();
    }

    private static boolean covers(LocalDate from, LocalDate to, LocalDate day) {
      return !day.isBefore(from) && (to == null || !day.isAfter(to));
    }
  }
}
