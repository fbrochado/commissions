package demo.reports.calc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class SplitsTest {
  @Test
  void leftoverCentGoesToTheLargestRemainder() {
    assertThat(Splits.credits(10_000, Map.of("a", 3_334, "b", 3_333, "c", 3_333))).isEqualTo(Map.of("a", 3_334L, "b", 3_333L, "c", 3_333L));
    // c has the largest remainder although a and b come first.
    assertThat(Splits.credits(2, Map.of("a", 3_333, "b", 3_333, "c", 3_334))).isEqualTo(Map.of("a", 1L, "b", 0L, "c", 1L));
  }

  @Test
  void tiesGoToTheLowestRepId() {
    assertThat(Splits.credits(1, Map.of("rep-b", 5_000, "rep-a", 5_000))).isEqualTo(Map.of("rep-a", 1L, "rep-b", 0L));
    assertThat(Splits.credits(3, Map.of("d", 2_500, "c", 2_500, "b", 2_500, "a", 2_500))).isEqualTo(Map.of("a", 1L, "b", 1L, "c", 1L, "d", 0L));
  }

  @Test
  void sharesMustTotalOneHundred() {
    assertThatIllegalArgumentException().isThrownBy(() -> Splits.credits(100, Map.of("a", 9_999)));
    assertThatIllegalArgumentException().isThrownBy(() -> Splits.credits(100, Map.of("a", 5_000, "b", 5_001)));
  }

  @Test
  void creditsAlwaysAddUpToTheAmount() {
    Random random = new Random(42);
    for (int round = 0; round < 5_000; round++) {
      long amount = 1 + random.nextLong(round % 2 == 0 ? 500 : 999_999_999_999L);
      Map<String, Integer> shares = randomShares(random);
      Map<String, Long> credits = Splits.credits(amount, shares);
      assertThat(credits.values().stream().mapToLong(Long::longValue).sum()).as("%s of %s", shares, amount).isEqualTo(amount);
      // Nobody is a whole cent away from the exact share.
      shares.forEach((rep, share) -> assertThat(Math.abs(credits.get(rep) * 10_000 - amount * share)).isLessThan(10_000));
    }
  }

  private static Map<String, Integer> randomShares(Random random) {
    Map<String, Integer> shares = new HashMap<>();
    int left = 10_000;
    for (int rep = random.nextInt(7); rep > 0 && left > 1; rep--) {
      int share = 1 + random.nextInt(left - 1);
      shares.put("rep-" + rep, share);
      left -= share;
    }
    shares.put("rep-0", left);
    return shares;
  }
}
