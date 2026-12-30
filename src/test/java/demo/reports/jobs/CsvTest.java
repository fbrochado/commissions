package demo.reports.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsvTest {
  @Test void quotesOnlyWhatNeedsIt() {
    assertThat(new Csv().row(Arrays.asList("plain", null, "a,b", "say \"hi\"", "two\nlines", "", "Ruíz")).toString())
        .isEqualTo("plain,,\"a,b\",\"say \"\"hi\"\"\",\"two\nlines\",,Ruíz\n");
  }

  @ParameterizedTest
  @ValueSource(strings = {"=1+1", "+1", "@SUM(A1)", "\tx", "-cmd", "-", "-1+1", "-6900.00-1", "- 5"})
  void formulasBecomeText(String value) { assertThat(Csv.cell(value)).isEqualTo("'" + value); }

  @Test void formulasAreAlsoQuoted() {
    assertThat(Csv.cell("=HYPERLINK(\"http://x\",\"y\")")).isEqualTo("\"'=HYPERLINK(\"\"http://x\"\",\"\"y\"\")\"");
    assertThat(Csv.cell("\r=1")).isEqualTo("\"'\r=1\"");
  }

  @ParameterizedTest
  @ValueSource(strings = {"-6900.00", "-5", "0.00", "22500.00", "a=b", "rep-a", "2026-04-05T12:00:00Z"})
  void numbersAndTextStay(String value) { assertThat(Csv.cell(value)).isEqualTo(value); }
}
