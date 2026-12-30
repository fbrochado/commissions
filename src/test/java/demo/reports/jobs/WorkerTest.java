package demo.reports.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import demo.reports.domain.JobStatus;
import demo.reports.domain.Outbox;
import demo.reports.domain.ReportData;
import demo.reports.domain.ReportJob;
import demo.reports.domain.ReportJobs;
import demo.reports.domain.ReportType;
import demo.reports.support.AppClock;
import demo.reports.support.Bugs;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The background threads are paused, so each test decides which step runs and where a crash happens. */
class WorkerTest extends LiveApp {
  @Autowired BackgroundWork background;
  @Autowired Worker worker;
  @Autowired OutboxRelay relay;
  @Autowired ReportStore store;
  @Autowired ReportJobs jobs;
  @Autowired ReportData data;
  @Autowired Outbox outbox;
  @Autowired AppClock clock;
  @Autowired Bugs bugs;
  @Autowired JdbcClient jdbc;
  @Autowired TransactionTemplate transaction;
  @Autowired MongoClient mongo;
  @Value("${spring.mongodb.uri}") String mongoUri;

  @BeforeEach void pause() { background.pause(); }
  @AfterEach void resume() { background.resume(); }

  @Test void crashBetweenSnapshotAndDone() {
    ReportJob requested = request("crash");
    ReportJob claimed = worker.claim().orElseThrow();
    worker.saveSnapshot(claimed);
    // Killed here: the snapshot exists, the job doesn't know.
    Document saved = snapshots().find().first();
    assertThat(jobs.get(requested.id()).status()).isEqualTo(JobStatus.RUNNING);
    assertThat(worker.claim()).as("the lease still holds").isEmpty();

    later(31);
    worker.runOnce();
    assertThat(jobs.get(requested.id()).status()).isEqualTo(JobStatus.COMPLETED);
    assertThat(snapshots().find().into(new ArrayList<>())).as("one snapshot, untouched").containsExactly(saved);
    assertThat(jobs.get(requested.id()).snapshotId()).isEqualTo("snap-" + requested.id());
  }

  @Test void crashBeforeTheSnapshot() {
    ReportJob requested = request("early-crash");
    worker.claim().orElseThrow();
    later(31);
    worker.runOnce();
    assertThat(jobs.get(requested.id())).returns(JobStatus.COMPLETED, ReportJob::status).returns(2, ReportJob::attempts);
    assertThat(snapshots().countDocuments()).isEqualTo(1);
  }

  @Test void threeCrashesFailTheJob() {
    ReportJob requested = request("crash-loop");
    for (int i = 0; i < 3; i++) {
      assertThat(worker.claim()).isPresent();
      later(31 * (i + 1));
    }
    worker.runOnce();
    ReportJob failed = jobs.get(requested.id());
    assertThat(failed.status()).isEqualTo(JobStatus.FAILED);
    assertThat(failed.error()).isEqualTo("The report could not be generated. Request it again.");
    assertThat(worker.claim()).isEmpty();
  }

  @Test void crashAfterTheLastSnapshotStillCompletes() {
    ReportJob requested = request("late-crash");
    worker.claim();
    later(31);
    worker.claim();
    later(62);
    worker.saveSnapshot(worker.claim().orElseThrow());
    later(93);
    worker.runOnce();
    assertThat(jobs.get(requested.id()).status()).isEqualTo(JobStatus.COMPLETED);
  }

  @Test void aSlowWorkerThatLostItsLeaseChangesNothing() {
    ReportJob requested = request("slow-worker");
    ReportJob slow = worker.claim().orElseThrow();
    later(31);
    ReportJob taken = worker.claim().orElseThrow();
    assertThat(worker.complete(slow)).isFalse();
    worker.giveBack(slow);
    assertThat(jobs.get(requested.id()).status()).isEqualTo(JobStatus.RUNNING);
    worker.saveSnapshot(taken);
    assertThat(worker.complete(taken)).isTrue();
  }

  @Test void parallelClaimsNeverShareAJob() throws Exception {
    for (int i = 0; i < 10; i++) request("parallel-" + i);
    Callable<Optional<ReportJob>> claim = worker::claim;
    List<String> ids = new ArrayList<>();
    try (var threads = Executors.newFixedThreadPool(8)) {
      for (var result : threads.invokeAll(java.util.Collections.nCopies(16, claim))) result.get().ifPresent(job -> ids.add(job.id()));
    }
    assertThat(ids).hasSizeLessThanOrEqualTo(10).doesNotHaveDuplicates();
    while (worker.claim().map(job -> ids.add(job.id())).isPresent()) { }
    assertThat(new HashSet<>(ids)).hasSize(10);
  }

  @Test void aLockedJobIsSkippedNotWaitedFor() {
    ReportJob first = request("locked");
    ReportJob second = request("free");
    transaction.executeWithoutResult(status -> {
      jdbc.sql("SELECT id FROM report_job WHERE id = :id FOR UPDATE").param("id", first.id()).query(String.class).single();
      // Not closed with try: that would wait for a blocked claim, which waits for this transaction.
      var other = Executors.newSingleThreadExecutor();
      try {
        assertThat(other.submit(() -> worker.claim()).get(10, TimeUnit.SECONDS).orElseThrow().id()).isEqualTo(second.id());
      } catch (Exception e) {
        throw new AssertionError(e);
      } finally {
        other.shutdown();
      }
    });
  }

  @Test void noTransactionIsOpenWhileRendering() {
    List<Boolean> open = new ArrayList<>();
    ReportData watched = (ReportData) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {ReportData.class}, (proxy, method, args) -> {
      open.add(TransactionSynchronizationManager.isActualTransactionActive());
      try { return method.invoke(data, args); } catch (InvocationTargetException e) { throw e.getCause(); }
    });
    request("no-transaction");
    new Worker(jdbc, new ReportWriter(watched), store, clock, bugs).runOnce();
    assertThat(open).containsExactly(false);
  }

  @Test void aFailureIsRetriedThenGivenUp() throws Exception {
    testRoute("PUT", "bugs", "{\"bugs\":[\"report-job-fails\"]}");
    ReportJob requested = request("bug");
    testRoute("PUT", "bugs", "{\"bugs\":[]}");
    worker.runOnce();
    assertThat(jobs.get(requested.id()).status()).isEqualTo(JobStatus.QUEUED);
    worker.runOnce();
    worker.runOnce();
    assertThat(jobs.get(requested.id())).returns(JobStatus.FAILED, ReportJob::status).returns(3, ReportJob::attempts);
    ReportJob healthy = request("no-bug");
    worker.runOnce();
    assertThat(jobs.get(healthy.id()).status()).isEqualTo(JobStatus.COMPLETED);
  }

  @Test void eventsArriveOnceEvenWhenSentTwice() {
    transaction.executeWithoutResult(status -> outbox.add("TEST_EVENT", "deal-1", "2026-Q1", Map.of("note", "x")));
    while (relay.runOnce().isZero()) { }
    List<Document> before = events().find().into(new ArrayList<>());
    assertThat(before).hasSize(count("SELECT count(*) FROM outbox"));
    assertThat(before).anySatisfy(event -> assertThat(event).containsEntry("type", "TEST_EVENT").containsEntry("subjectId", "deal-1").containsEntry("periodId", "2026-Q1"));
    // Killed before marking them published.
    jdbc.sql("UPDATE outbox SET published_at = NULL").update();
    while (relay.runOnce().isZero()) { }
    assertThat(events().find().into(new ArrayList<>())).containsExactlyInAnyOrderElementsOf(before);
    assertThat(count("SELECT count(*) FROM outbox WHERE published_at IS NULL")).isZero();
  }

  @Test void rebuildMakesTheFeedEqualTheOutbox() {
    while (relay.runOnce().isZero()) { }
    List<Document> right = events().find().into(new ArrayList<>());
    assertThat(right).hasSizeGreaterThan(1);
    events().deleteOne(new Document("_id", right.getFirst().get("_id")));
    events().updateOne(new Document("_id", right.getLast().get("_id")), new Document("$set", new Document("type", "WRONG")));
    events().insertOne(new Document("_id", "event-unknown"));
    assertThat(relay.rebuild()).isEqualTo(right.size());
    assertThat(events().find().into(new ArrayList<>())).containsExactlyInAnyOrderElementsOf(right);
  }

  private ReportJob request(String key) { return jobs.request(ReportType.PAYOUT_SUMMARY, "2026-Q1", null, key); }

  private void later(int seconds) { clock.freeze(Instant.parse("2026-04-05T12:00:00Z").plusSeconds(seconds)); }

  private int count(String sql) { return jdbc.sql(sql).query(Integer.class).single(); }

  private MongoCollection<Document> snapshots() { return collection("reportSnapshots"); }
  private MongoCollection<Document> events() { return collection("auditEvents"); }
  private MongoCollection<Document> collection(String name) { return mongo.getDatabase(new ConnectionString(mongoUri).getDatabase()).getCollection(name); }
}
