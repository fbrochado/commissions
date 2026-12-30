package demo.reports.support;

/** What the test routes need from a component with its own data or background work. */
public interface TestResettable {
  /** Takes no new work, and returns once the work in hand is finished. */
  void pause();

  /** Deletes the component's own data. Only called while paused. */
  void clear();

  void resume();
}
