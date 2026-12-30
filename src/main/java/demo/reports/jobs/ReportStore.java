package demo.reports.jobs;

import static com.mongodb.client.model.Filters.eq;

import com.mongodb.ConnectionString;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.BulkWriteOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReplaceOneModel;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.UpdateOptions;
import demo.reports.domain.ReportFiles;
import demo.reports.domain.ReportJob;
import demo.reports.domain.ReportType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The MongoDB side of reports. Every write can be repeated without changing the result. */
@Component
class ReportStore implements ReportFiles {
  private final MongoCollection<Document> snapshots;
  private final MongoCollection<Document> templates;
  private final MongoCollection<Document> audit;

  ReportStore(MongoClient client, @Value("${spring.mongodb.uri}") String uri) {
    // PostgreSQL is told about these writes, so they have to survive a crash of MongoDB first.
    MongoDatabase database = client.getDatabase(new ConnectionString(uri).getDatabase())
        .withWriteConcern(WriteConcern.MAJORITY.withJournal(true));
    snapshots = database.getCollection("reportSnapshots");
    templates = database.getCollection("reportTemplates");
    audit = database.getCollection("auditEvents");
  }

  static String snapshotId(String jobId) { return "snap-" + jobId; }

  /** Only the first save counts: a repeated attempt can't replace a file someone may have downloaded. */
  void save(ReportJob job, int templateVersion, String fileName, String csv, Instant createdAt) {
    Document fields = new Document("jobId", job.id()).append("type", job.type().name()).append("periodId", job.periodId())
        .append("repId", job.repId()).append("runId", job.runId()).append("templateVersion", templateVersion)
        .append("fileName", fileName).append("csv", csv).append("sha256", sha256(csv)).append("createdAt", Date.from(createdAt));
    snapshots.updateOne(eq(snapshotId(job.id())), new Document("$setOnInsert", fields), new UpdateOptions().upsert(true));
  }

  boolean hasSnapshot(String jobId) { return snapshots.countDocuments(eq(snapshotId(jobId))) > 0; }

  Optional<Snapshot> snapshot(String id) {
    return Optional.ofNullable(snapshots.find(eq(id)).first())
        .map(found -> new Snapshot(id, found.getString("fileName"), found.getString("csv"), found.getString("sha256")));
  }

  @Override public Optional<FileInfo> find(String snapshotId) {
    if (snapshotId == null) return Optional.empty();
    return Optional.ofNullable(snapshots.find(eq(snapshotId)).projection(Projections.include("fileName", "sha256")).first())
        .map(found -> new FileInfo(found.getString("fileName"), found.getString("sha256")));
  }

  void seedTemplates() {
    for (Template template : Template.BUILT_IN) {
      Document fields = new Document("type", template.type().name()).append("version", template.version())
          .append("title", template.title()).append("columns", template.columns());
      templates.updateOne(eq(template.type() + "-v" + template.version()), new Document("$setOnInsert", fields), new UpdateOptions().upsert(true));
    }
  }

  /** The newest version. */
  Template template(ReportType type) {
    Document found = templates.find(eq("type", type.name())).sort(Sorts.descending("version")).first();
    if (found == null) throw new IllegalStateException("No template for " + type);
    return new Template(type, found.getInteger("version"), found.getString("title"), found.getList("columns", String.class));
  }

  /** Replaced by event id, so publishing an event twice leaves one. */
  void saveEvents(List<AuditEvent> events) {
    if (events.isEmpty()) return;
    audit.bulkWrite(events.stream().map(event -> new ReplaceOneModel<>(eq(event.id()), event.toDocument(), new ReplaceOptions().upsert(true))).toList(),
        new BulkWriteOptions().ordered(false));
  }

  void forEachEventIds(int size, Consumer<List<String>> batch) {
    String last = "";
    while (true) {
      List<String> ids = audit.find(Filters.gt("_id", last)).sort(Sorts.ascending("_id")).limit(size)
          .projection(Projections.include("_id")).map(found -> found.getString("_id")).into(new java.util.ArrayList<>());
      if (ids.isEmpty()) return;
      batch.accept(ids);
      last = ids.getLast();
    }
  }

  void deleteEvents(Collection<String> ids) {
    if (!ids.isEmpty()) audit.deleteMany(Filters.in("_id", ids));
  }

  void clear() {
    snapshots.deleteMany(new Document());
    audit.deleteMany(new Document());
    templates.deleteMany(new Document());
    seedTemplates();
  }

  record AuditEvent(String id, String type, String payload, Instant createdAt) {
    Document toDocument() {
      Document data = Document.parse(payload);
      return new Document("_id", id).append("type", type).append("subjectId", data.get("subjectId"))
          .append("periodId", data.get("periodId")).append("payload", data).append("createdAt", Date.from(createdAt));
    }
  }

  static String sha256(String text) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
