package demo.reports.domain;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads and writes deal rows; the rules are in DealService. */
@Repository
public class Deals {
  /** Null fields don't filter. */
  public record Filter(String periodId, String repId, Deal.Status status) {
    public static final Filter ALL = new Filter(null, null, null);
  }

  /** The last deal already seen, in the listing order. */
  public record Position(LocalDate closedOn, String id) {}

  private static final String WHERE = """
       WHERE (:period::text IS NULL OR d.period_id = :period) AND (:status::text IS NULL OR d.status = :status)
         AND (:rep::text IS NULL OR EXISTS (SELECT 1 FROM deal_split s WHERE s.deal_id = d.id AND s.rep_id = :rep))
      """;

  private final JdbcClient jdbc;

  Deals(JdbcClient jdbc) { this.jdbc = jdbc; }

  private record SplitRow(String dealId, Deal.Split split) {}

  public Optional<Deal> find(String id) {
    return withSplits(jdbc.sql("SELECT d.* FROM deal d WHERE d.id = :id").param("id", id)).stream().findFirst();
  }

  Optional<Deal> findByKey(String idempotencyKey) {
    return withSplits(jdbc.sql("SELECT d.* FROM deal d WHERE d.idempotency_key = :key").param("key", idempotencyKey)).stream().findFirst();
  }

  /** By closing date, then id: the order commissions run in. */
  public List<Deal> list(Filter filter, Position after, int limit) {
    return withSplits(filtered("SELECT d.* FROM deal d" + WHERE + """
          AND (:afterDate::date IS NULL OR (d.closed_on, d.id COLLATE "C") > (:afterDate::date, :afterId::text))
        ORDER BY d.closed_on, d.id COLLATE "C" LIMIT :limit""", filter)
        .param("afterDate", after == null ? null : after.closedOn().toString(), Types.VARCHAR)
        .param("afterId", after == null ? null : after.id(), Types.VARCHAR).param("limit", limit));
  }

  public int count(Filter filter) {
    return filtered("SELECT count(*) FROM deal d" + WHERE, filter).query(Integer.class).single();
  }

  /** The deals a calculation counts. */
  List<Deal> booked(String periodId) {
    return withSplits(jdbc.sql("SELECT d.* FROM deal d WHERE d.period_id = :id AND d.status = 'BOOKED' ORDER BY d.closed_on, d.id COLLATE \"C\"")
        .param("id", periodId));
  }

  /** The key can be null; one that is taken breaks the unique constraint, and with it the whole transaction. */
  void insert(Deal deal, String idempotencyKey) {
    jdbc.sql("""
        INSERT INTO deal (id, customer, amount_cents, closed_on, period_id, idempotency_key)
        VALUES (:id, :customer, :amount, :closedOn, :period, :key)
        """).param("key", idempotencyKey, Types.VARCHAR)
        .param("id", deal.id()).param("customer", deal.customer()).param("amount", deal.amountCents())
        .param("closedOn", deal.closedOn()).param("period", deal.periodId()).update();
    for (Deal.Split split : deal.splits()) {
      jdbc.sql("INSERT INTO deal_split (deal_id, rep_id, share_bp, credit_cents) VALUES (:deal, :rep, :share, :credit)")
          .param("deal", deal.id()).param("rep", split.repId()).param("share", split.shareBp()).param("credit", split.creditCents()).update();
    }
  }

  void cancel(String id, Instant at) {
    jdbc.sql("UPDATE deal SET status = 'CANCELLED', cancelled_at = :at WHERE id = :id").param("at", Sql.ts(at)).param("id", id).update();
  }

  private JdbcClient.StatementSpec filtered(String sql, Filter filter) {
    return jdbc.sql(sql).param("period", filter.periodId(), Types.VARCHAR).param("rep", filter.repId(), Types.VARCHAR)
        .param("status", filter.status() == null ? null : filter.status().name(), Types.VARCHAR);
  }

  private List<Deal> withSplits(JdbcClient.StatementSpec query) {
    List<Deal> deals = query.query((rs, row) -> new Deal(rs.getString("id"), rs.getString("customer"), rs.getLong("amount_cents"),
        rs.getObject("closed_on", LocalDate.class), rs.getString("period_id"), Deal.Status.valueOf(rs.getString("status")),
        Sql.instant(rs, "cancelled_at"), List.of())).list();
    if (deals.isEmpty()) return deals;
    Map<String, List<Deal.Split>> splits = jdbc
        .sql("SELECT deal_id, rep_id, share_bp, credit_cents FROM deal_split WHERE deal_id IN (:ids) ORDER BY rep_id COLLATE \"C\"")
        .param("ids", deals.stream().map(Deal::id).toList())
        .query((rs, row) -> new SplitRow(rs.getString("deal_id"),
            new Deal.Split(rs.getString("rep_id"), rs.getInt("share_bp"), rs.getLong("credit_cents")))).list().stream()
        .collect(Collectors.groupingBy(SplitRow::dealId, Collectors.mapping(SplitRow::split, Collectors.toList())));
    return deals.stream().map(deal -> new Deal(deal.id(), deal.customer(), deal.amountCents(), deal.closedOn(), deal.periodId(),
        deal.status(), deal.cancelledAt(), splits.getOrDefault(deal.id(), List.of()))).toList();
  }
}
