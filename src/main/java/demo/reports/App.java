package demo.reports;

import com.mongodb.client.MongoClient;
import graphql.schema.GraphQLScalarType;
import graphql.schema.Coercing;
import java.util.Map;
import org.bson.Document;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;
import org.w3c.dom.Element;

@SpringBootApplication
public class App {
  public static void main(String[] args) { SpringApplication.run(App.class, args); }

  @Bean
  RuntimeWiringConfigurer scalars() {
    Coercing<Object, Object> text = new Coercing<>() {};
    return wiring -> { for (String name : new String[] {"Money", "Percent", "Date", "DateTime"}) wiring.scalar(GraphQLScalarType.newScalar().name(name).coercing(text).build()); };
  }

  @Controller
  static class Health {
    private final JdbcClient jdbc; private final MongoClient mongo;
    Health(JdbcClient jdbc, MongoClient mongo) { this.jdbc = jdbc; this.mongo = mongo; }
    @QueryMapping String health() { return "ok"; }
    @GetMapping("/health/live") @ResponseBody Map<String, String> live() { return Map.of("status", "ok"); }
    @GetMapping("/health/ready") @ResponseBody Map<String, String> ready() {
      jdbc.sql("select count(*) from rep").query(Long.class).single();
      mongo.getDatabase("demo_reports").runCommand(new Document("ping", 1));
      return Map.of("status", "ok");
    }
  }

  @Endpoint
  static class ReportsEndpoint {
    @PayloadRoot(namespace = "urn:demo:reports:v1", localPart = "ListReports") @ResponsePayload
    Element list(@RequestPayload Element request) { return request.getOwnerDocument().createElementNS("urn:demo:reports:v1", "ListReportsResponse"); }
  }
}
