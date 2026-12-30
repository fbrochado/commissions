package demo.reports.calc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Prices one rep's credit of one period. */
public final class Commission {
  public enum Mode { MARGINAL, RETROACTIVE }

  /** upToCents is inclusive, and null on the last tier. */
  public record Tier(int position, Long upToCents, int rateBp) {}

  public record PlanVersion(String id, Mode mode, List<Tier> tiers) {
    public PlanVersion {
      tiers = tiers.stream().sorted(Comparator.comparingInt(Tier::position)).toList();
    }
  }

  /** A rep's share of a deal, with the plan version in force on the day it closed. */
  public record Credit(String dealId, LocalDate closedOn, long cents, PlanVersion plan) {}

  public record Line(String dealId, String planVersionId, int tier, long creditCents, int rateBp, long amountCents) {}

  /** The deliberate bugs. Healthy runs use NONE. */
  public record Faults(boolean roundHalfEven, boolean retroAsMarginal) {
    public static final Faults NONE = new Faults(false, false);
  }

  private Commission() {}

  /** One line per deal and tier reached, in order of closing date and deal id, each rounded on its own. */
  public static List<Line> lines(List<Credit> credits, Faults faults) {
    List<Credit> ordered = credits.stream()
        .sorted(Comparator.comparing(Credit::closedOn).thenComparing(Credit::dealId)).toList();
    long total = ordered.stream().mapToLong(Credit::cents).reduce(0, Math::addExact);
    List<Line> lines = new ArrayList<>();
    long before = 0;
    for (Credit credit : ordered) {
      if (credit.cents() < 0) throw new IllegalArgumentException("Negative credit on " + credit.dealId());
      if (credit.cents() == 0) continue;
      if (credit.plan().mode() == Mode.RETROACTIVE && !faults.retroAsMarginal()) {
        lines.add(line(credit, tierAt(credit.plan(), total), credit.cents(), faults));
      } else {
        addSlices(lines, credit, before, faults);
      }
      before = Math.addExact(before, credit.cents());
    }
    return lines;
  }

  public static long total(List<Line> lines) {
    return lines.stream().mapToLong(Line::amountCents).reduce(0, Math::addExact);
  }

  private static void addSlices(List<Line> lines, Credit credit, long before, Faults faults) {
    long from = before;
    long end = Math.addExact(before, credit.cents());
    while (from < end) {
      // The next cent decides the tier, so a bound that is exactly reached still belongs to its own tier.
      Tier tier = tierAt(credit.plan(), from + 1);
      long to = tier.upToCents() == null ? end : Math.min(end, tier.upToCents());
      lines.add(line(credit, tier, to - from, faults));
      from = to;
    }
  }

  private static Tier tierAt(PlanVersion plan, long credit) {
    return plan.tiers().stream().filter(tier -> tier.upToCents() == null || credit <= tier.upToCents()).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Plan version " + plan.id() + " has no tier for " + credit + " cents"));
  }

  private static Line line(Credit credit, Tier tier, long cents, Faults faults) {
    long amount = Decimals.scale(cents, tier.rateBp(), 10_000, faults.roundHalfEven());
    return new Line(credit.dealId(), credit.plan().id(), tier.position(), cents, tier.rateBp(), amount);
  }
}
