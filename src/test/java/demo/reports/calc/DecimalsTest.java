package demo.reports.calc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DecimalsTest {
  @ParameterizedTest
  @CsvSource({"0,0.00", "5,0.05", "-5,-0.05", "2250000,22500.00", "-690000,-6900.00", "12000,120.00", "-9223372036854775808,-92233720368547758.08"})
  void formatsWithTwoPlaces(long value, String text) {
    assertThat(Decimals.format(value)).isEqualTo(text);
  }

  @ParameterizedTest
  @CsvSource({"0.00,0", "0.01,1", "-900.00,-90000", "99999999999999.99,9999999999999999"})
  void parsesTwoPlaces(String text, long value) {
    assertThat(Decimals.parse(text)).isEqualTo(value);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "1", "1.0", "1.000", "1,00", ".50", "01.00", "+1.00", " 1.00", "1.00\n", "1e2", "NaN", "100000000000000.00", "\u0661.\u0660\u0660"})
  void refusesAnythingElse(String text) {
    assertThatIllegalArgumentException().isThrownBy(() -> Decimals.parse(text));
  }

  @Test
  void halvesRoundAwayFromZero() {
    assertThat(Decimals.scale(10_075, 600, 10_000)).isEqualTo(605);
    assertThat(Decimals.scale(-10_075, 600, 10_000)).isEqualTo(-605);
    assertThat(Decimals.scale(10_074, 600, 10_000)).isEqualTo(604);
    assertThat(Decimals.scale(10_075, 600, 10_000, true)).isEqualTo(604);
    assertThat(Decimals.scale(10_025, 600, 10_000, true)).isEqualTo(602);
  }

  @Test
  void percentOfNothingIsZero() {
    assertThat(Decimals.percentBp(100, 0)).isZero();
    assertThat(Decimals.percentBp(30_000_000, 25_000_000)).isEqualTo(12_000);
    assertThat(Decimals.percentBp(4_000_000, 25_000_000)).isEqualTo(1_600);
  }
}
