package demo.reports.support;

import com.mongodb.client.MongoClient;
import java.util.Map;
import org.bson.Document;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class Health {
  private final JdbcClient jdbc;
  private final MongoClient mongo;

  Health(JdbcClient jdbc, MongoClient mongo) {
    this.jdbc = jdbc;
    this.mongo = mongo;
  }

  @GetMapping("/health/live")
  Map<String, String> live() {
    return Map.of("status", "ok");
  }

  @GetMapping("/health/ready")
  ResponseEntity<Map<String, String>> ready() {
    try {
      jdbc.sql("SELECT count(*) FROM period").query(Long.class).single();
      mongo.getDatabase("admin").runCommand(new Document("ping", 1));
      return ResponseEntity.ok(Map.of("status", "ok"));
    } catch (RuntimeException e) {
      LoggerFactory.getLogger(Health.class).warn("Not ready: {}", e.getMessage());
      return ResponseEntity.status(503).body(Map.of("status", "unavailable"));
    }
  }
}
