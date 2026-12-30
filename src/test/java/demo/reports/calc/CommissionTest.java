package demo.reports.calc;

import static org.assertj.core.api.Assertions.assertThat;

import demo.reports.calc.Commission.Credit;
import demo.reports.calc.Commission.Faults;
import demo.reports.calc.Commission.Line;
import demo.reports.calc.Commission.Mode;
import demo.reports.calc.Commission.PlanVersion;
import demo.reports.calc.Commission.Tier;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Amounts are cents. */
class CommissionTest {
  private static final List<Tier> TIERS = List.of(new Tier(1, 20_000_000L, 600), new Tier(2, 25_000_000L, 900), new Tier(3, null, 1_200));
  private static final PlanVersion MARGINAL = new PlanVersion("standard", Mode.MARGINAL, TIERS);
  private static final PlanVersion RETRO = new PlanVersion("retro", Mode.RETROACTIVE, TIERS);

  @Test
  void repAUnderTheMarginalPlan() {
    List<Line> lines = Commission.lines(repA(MARGINAL), Faults.NONE);
    assertThat(lines).containsExactly(
        new Line("deal-1", "standard", 1, 18_000_000, 600, 1_080_000),
        new Line("deal-2", "standard", 1, 2_000_000, 600, 120_000),
        new Line("deal-2", "standard", 2, 4_000_000, 900, 360_000),
        new Line("deal-3", "standard", 2, 1_000_000, 900, 90_000),
        new Line("deal-3", "standard", 3, 5_000_000, 1_200, 600_000));
    assertThat(Commission.total(lines)).isEqualTo(2_250_000);
  }

  @Test
  void repBAndRepC() {
    assertThat(total(List.of(credit("deal-2", "2026-02-10", 4_000_000, MARGINAL)))).isEqualTo(240_000);
    assertThat(total(List.of(credit("deal-4", "2026-03-12", 30_000_000, RETRO)))).isEqualTo(3_600_000);
  }

  @Test
  void repAsDealsUnderTheRetroactivePlan() {
    assertThat(total(repA(RETRO))).isEqualTo(3_600_000);
  }

  @Test
  void withoutTheSharedDealRepAEarns6900Less() {
    List<Credit> rest = repA(MARGINAL).stream().filter(credit -> !credit.dealId().equals("deal-2")).toList();
    assertThat(total(rest) - total(repA(MARGINAL))).isEqualTo(-690_000);
  }

  @Test
  void halfACentRoundsAwayFromZero() {
    List<Credit> deal = List.of(credit("deal", "2026-01-01", 10_075, MARGINAL));
    assertThat(total(deal)).isEqualTo(605);
    assertThat(Commission.total(Commission.lines(deal, new Faults(true, false)))).isEqualTo(604);
  }

  @ParameterizedTest
  @CsvSource({
      "19999999, 1200000, 1200000",
      "20000000, 1200000, 1200000",
      // One cent over the bound: too little to show marginally, a new price for everything retroactively.
      "20000001, 1200000, 1800000",
      "25000000, 1650000, 2250000",
      "25000001, 1650000, 3000000",
      "1, 0, 0",
      "0, 0, 0"})
  void boundaryCents(long credited, long marginal, long retroactive) {
    assertThat(total(List.of(credit("deal", "2026-01-01", credited, MARGINAL)))).isEqualTo(marginal);
    assertThat(total(List.of(credit("deal", "2026-01-01", credited, RETRO)))).isEqualTo(retroactive);
  }

  @Test
  void theRunningTotalCarriesAcrossPlanVersions() {
    PlanVersion later = new PlanVersion("standard-v2", Mode.MARGINAL, List.of(new Tier(1, 20_000_000L, 1_000), new Tier(2, null, 2_000)));
    List<Line> lines = Commission.lines(List.of(credit("one", "2026-01-01", 15_000_000, MARGINAL), credit("two", "2026-02-01", 10_000_000, later)), Faults.NONE);
    assertThat(lines).containsExactly(
        new Line("one", "standard", 1, 15_000_000, 600, 900_000),
        new Line("two", "standard-v2", 1, 5_000_000, 1_000, 500_000),
        new Line("two", "standard-v2", 2, 5_000_000, 2_000, 1_000_000));
  }

  @Test
  void sameDayDealsRunInIdOrder() {
    List<Line> lines = Commission.lines(List.of(credit("b", "2026-01-01", 20_000_000, MARGINAL), credit("a", "2026-01-01", 20_000_000, MARGINAL)), Faults.NONE);
    assertThat(lines).extracting(Line::dealId).containsExactly("a", "b", "b");
  }

  @Test
  void retroAsMarginalIsTheBug() {
    assertThat(Commission.total(Commission.lines(repA(RETRO), new Faults(false, true)))).isEqualTo(2_250_000);
  }

  @Test
  void linesAddUpForAnyDeals() {
    Random random = new Random(7);
    for (int round = 0; round < 2_000; round++) {
      List<Credit> credits = new ArrayList<>();
      for (int deal = random.nextInt(12); deal >= 0; deal--) {
        credits.add(credit("deal-" + deal, "2026-01-0" + (1 + random.nextInt(5)), random.nextLong(12_000_000), MARGINAL));
      }
      long credited = credits.stream().mapToLong(Credit::cents).sum();
      List<Line> lines = Commission.lines(credits, Faults.NONE);
      assertThat(lines.stream().mapToLong(Line::creditCents).sum()).isEqualTo(credited);

      // Priced in one go, without rounding, in ten-thousandths of a cent. Each line may be half a cent off.
      long exact = slice(credited, 0, 20_000_000) * 600 + slice(credited, 20_000_000, 25_000_000) * 900 + slice(credited, 25_000_000, Long.MAX_VALUE) * 1_200;
      assertThat(Math.abs(Commission.total(lines) * 10_000 - exact)).isLessThanOrEqualTo(5_000L * lines.size());

      List<Credit> shuffled = new ArrayList<>(credits);
      Collections.shuffle(shuffled, random);
      assertThat(Commission.lines(shuffled, Faults.NONE)).isEqualTo(lines);

      List<Line> retro = Commission.lines(credits.stream().map(it -> new Credit(it.dealId(), it.closedOn(), it.cents(), RETRO)).toList(), Faults.NONE);
      assertThat(retro).extracting(Line::rateBp).allMatch(rate -> rate == (credited <= 20_000_000 ? 600 : credited <= 25_000_000 ? 900 : 1_200));
      assertThat(retro.stream().mapToLong(Line::creditCents).sum()).isEqualTo(credited);
    }
  }

  private static long slice(long credited, long from, long to) {
    return Math.max(0, Math.min(credited, to) - from);
  }

  private static List<Credit> repA(PlanVersion plan) {
    return List.of(credit("deal-1", "2026-01-20", 18_000_000, plan), credit("deal-2", "2026-02-10", 6_000_000, plan), credit("deal-3", "2026-03-05", 6_000_000, plan));
  }

  private static Credit credit(String deal, String closedOn, long cents, PlanVersion plan) {
    return new Credit(deal, LocalDate.parse(closedOn), cents, plan);
  }

  private static long total(List<Credit> credits) {
    return Commission.total(Commission.lines(credits, Faults.NONE));
  }
}
