package demo.reports.calc;

import java.math.BigInteger;
import java.util.regex.Pattern;

/** Two-place decimals held as whole numbers: cents, and basis points for percentages. */
public final class Decimals {
  private static final Pattern TWO_PLACES = Pattern.compile("-?(0|[1-9]\\d{0,13})\\.\\d{2}");
  private static final BigInteger HUNDRED = BigInteger.valueOf(100);

  private Decimals() {}

  /** 2250000 becomes "22500.00". */
  public static String format(long hundredths) {
    BigInteger[] parts = BigInteger.valueOf(hundredths).abs().divideAndRemainder(HUNDRED);
    return "%s%s.%02d".formatted(hundredths < 0 ? "-" : "", parts[0], parts[1].intValue());
  }

  /** Needs exactly two places, as the contract says. */
  public static long parse(String text) {
    if (!TWO_PLACES.matcher(text).matches()) throw new IllegalArgumentException("Not a decimal with two places, like 22500.00");
    return Long.parseLong(text.replace(".", ""));
  }

  /** value * numerator / denominator (above zero), rounded to the nearest whole; halves go away from zero. */
  public static long scale(long value, long numerator, long denominator) {
    return scale(value, numerator, denominator, false);
  }

  /** part of whole in basis points; 0 when there is no whole. */
  public static long percentBp(long part, long whole) {
    return whole == 0 ? 0 : scale(part, 10_000, whole);
  }

  static long scale(long value, long numerator, long denominator, boolean halfEven) {
    BigInteger product = BigInteger.valueOf(value).multiply(BigInteger.valueOf(numerator));
    BigInteger[] parts = product.abs().divideAndRemainder(BigInteger.valueOf(denominator));
    int half = parts[1].shiftLeft(1).compareTo(BigInteger.valueOf(denominator));
    boolean up = half > 0 || half == 0 && (!halfEven || parts[0].testBit(0));
    BigInteger rounded = up ? parts[0].add(BigInteger.ONE) : parts[0];
    return (product.signum() < 0 ? rounded.negate() : rounded).longValueExact();
  }
}
