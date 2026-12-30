package demo.reports.domain;

import demo.reports.calc.Commission;
import java.time.LocalDate;
import java.util.List;

public record Plan(String id, String name, List<Version> versions) {
  /** effectiveTo is inclusive; null means still in force. */
  public record Version(LocalDate effectiveFrom, LocalDate effectiveTo, Commission.PlanVersion rules) {}
}
