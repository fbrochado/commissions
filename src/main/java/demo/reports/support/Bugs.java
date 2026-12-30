package demo.reports.support;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Deliberate bugs for proving that tests can fail. Always off without test mode. */
@Component
public class Bugs {
  public static final String CLAWBACK_REVERSES_DEAL = "clawback-reverses-deal";
  public static final String ROUND_HALF_EVEN = "round-half-even";
  public static final String RETRO_AS_MARGINAL = "retro-as-marginal";
  public static final String CLOSED_PERIOD_EDITABLE = "closed-period-editable";
  public static final String REPORT_JOB_FAILS = "report-job-fails";
  public static final String CONTRACT_BREAK = "contract-break";
  public static final String SLOW = "slow";
  public static final List<String> KNOWN = List.of(CLAWBACK_REVERSES_DEAL, ROUND_HALF_EVEN, RETRO_AS_MARGINAL,
      CLOSED_PERIOD_EDITABLE, REPORT_JOB_FAILS, CONTRACT_BREAK, SLOW);

  private final boolean testMode;
  private volatile Set<String> global = Set.of();
  private final ThreadLocal<Set<String>> request = ThreadLocal.withInitial(Set::of);
  private final Set<String> failingJobs = ConcurrentHashMap.newKeySet();

  public Bugs(@Value("${demo.test-mode:false}") boolean testMode) {
    this.testMode = testMode;
  }

  /** True when the global switch or this request's X-Test-Bug header turns the bug on. */
  public boolean isOn(String bug) {
    return testMode && (global.contains(bug) || request.get().contains(bug));
  }

  /** Whether report-job-fails was on when this job was requested: the worker has no request header to look at. */
  public boolean jobMustFail(String jobId) {
    return testMode && failingJobs.contains(jobId);
  }

  /** Called while the job is being requested. */
  public void rememberJob(String jobId) {
    if (isOn(REPORT_JOB_FAILS)) failingJobs.add(jobId);
  }

  public Set<String> active() {
    return new TreeSet<>(global);
  }

  /** Replaces the global switches. */
  public void set(Collection<String> bugs) {
    global = Set.copyOf(bugs);
  }

  public void reset() {
    global = Set.of();
    failingJobs.clear();
  }

  void beginRequest(String header) {
    if (!testMode || header == null) return;
    request.set(Arrays.stream(header.split(",")).map(String::trim).collect(Collectors.toUnmodifiableSet()));
  }

  void endRequest() {
    request.remove();
  }
}
