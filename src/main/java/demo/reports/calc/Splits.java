package demo.reports.calc;

import java.math.BigInteger;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** Divides a deal's amount between its reps without losing a cent. */
public final class Splits {
  private static final BigInteger WHOLE = BigInteger.valueOf(10_000);

  private Splits() {}

  /** Shares are basis points and must total 10000. Leftover cents go to the largest remainders, then the lowest rep id. */
  public static SortedMap<String, Long> credits(long amountCents, Map<String, Integer> sharesBp) {
    if (sharesBp.values().stream().mapToLong(Integer::longValue).sum() != 10_000) {
      throw new IllegalArgumentException("Shares must total 100.00");
    }
    SortedMap<String, Long> credits = new TreeMap<>();
    SortedMap<String, BigInteger> remainders = new TreeMap<>();
    long left = amountCents;
    for (var share : sharesBp.entrySet()) {
      BigInteger[] parts = BigInteger.valueOf(amountCents).multiply(BigInteger.valueOf(share.getValue())).divideAndRemainder(WHOLE);
      credits.put(share.getKey(), parts[0].longValueExact());
      remainders.put(share.getKey(), parts[1]);
      left -= parts[0].longValueExact();
    }
    // The sort is stable and the map is in rep id order, which settles ties.
    List<String> byRemainder = remainders.entrySet().stream()
        .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder())).map(Map.Entry::getKey).toList();
    for (String rep : byRemainder.subList(0, (int) left)) credits.merge(rep, 1L, Long::sum);
    return credits;
  }
}
