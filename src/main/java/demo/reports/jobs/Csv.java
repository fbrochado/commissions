package demo.reports.jobs;

import java.util.List;
import java.util.regex.Pattern;

/** RFC 4180 with LF line ends. */
final class Csv {
  private static final Pattern NUMBER = Pattern.compile("-\\d+(\\.\\d+)?");
  private final StringBuilder out = new StringBuilder();

  Csv row(List<String> values) {
    for (int i = 0; i < values.size(); i++) out.append(i == 0 ? "" : ",").append(cell(values.get(i)));
    out.append('\n');
    return this;
  }

  /** Null is an empty column. */
  static String cell(String value) {
    if (value == null || value.isEmpty()) return "";
    String safe = isFormula(value) ? "'" + value : value;
    boolean quote = safe.chars().anyMatch(c -> c == ',' || c == '"' || c == '\n' || c == '\r');
    return quote ? "\"" + safe.replace("\"", "\"\"") + "\"" : safe;
  }

  /** Spreadsheets run such cells as formulas; negative amounts must stay numbers. */
  private static boolean isFormula(String value) {
    return "=+@\t\r".indexOf(value.charAt(0)) >= 0 || value.charAt(0) == '-' && !NUMBER.matcher(value).matches();
  }

  @Override public String toString() { return out.toString(); }
}
