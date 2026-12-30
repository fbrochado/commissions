package demo.reports.support;

import demo.reports.domain.Seeds;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Doesn't exist without TEST_MODE=true, so its paths answer 404 like any unknown one. */
@RestController
@RequestMapping("/__test__")
@ConditionalOnProperty(name = "demo.test-mode", havingValue = "true")
class TestRoutes {
  private final Seeds seeds;
  private final AppClock clock;
  private final Bugs bugs;
  private final List<TestResettable> resettables;
  private final JsonMapper json;

  TestRoutes(Seeds seeds, AppClock clock, Bugs bugs, List<TestResettable> resettables, JsonMapper json) {
    this.seeds = seeds;
    this.clock = clock;
    this.bugs = bugs;
    this.resettables = resettables;
    this.json = json;
  }

  @PostMapping(path = "/reset", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  synchronized void reset(@RequestBody(required = false) String body) {
    JsonNode name = read(body).path("seed");
    Seeds.Seed seed = switch (name.isMissingNode() ? "default" : text(name, "seed")) {
      case "empty" -> Seeds.Seed.EMPTY;
      case "default" -> Seeds.Seed.DEFAULT;
      case "closed" -> Seeds.Seed.CLOSED;
      default -> throw new IllegalArgumentException("seed must be empty, default or closed");
    };
    resettables.forEach(TestResettable::pause);
    try {
      bugs.reset();
      clock.freeze(AppClock.SEED_START);
      seeds.reset(seed);
      resettables.forEach(TestResettable::clear);
    } finally {
      resettables.forEach(TestResettable::resume);
    }
  }

  /** { "now": "..." } freezes the clock; { "now": null } or null returns to real time. */
  @PutMapping(path = "/clock", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void clock(@RequestBody String body) {
    JsonNode root = read(body);
    if (root.isObject() && !root.has("now")) throw new IllegalArgumentException("now is missing");
    JsonNode now = root.path("now");
    try {
      clock.freeze(root.isNull() || now.isNull() ? null : Instant.parse(text(now, "now")));
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException("now must look like 2026-04-05T12:00:00Z");
    }
  }

  @GetMapping("/bugs")
  Map<String, Collection<String>> bugs() {
    return Map.of("bugs", bugs.active(), "known", Bugs.KNOWN);
  }

  @PutMapping(path = "/bugs", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void bugs(@RequestBody String body) {
    JsonNode names = read(body).path("bugs");
    if (!names.isArray()) throw new IllegalArgumentException("bugs must be a list");
    List<String> wanted = new ArrayList<>();
    names.forEach(name -> wanted.add(text(name, "bugs")));
    // A misspelled switch would make a test look like it caught nothing.
    if (!Bugs.KNOWN.containsAll(wanted)) throw new IllegalArgumentException("Known bugs: " + String.join(", ", Bugs.KNOWN));
    bugs.set(wanted);
  }

  @PostMapping(path = "/worker", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  synchronized void worker(@RequestBody String body) {
    JsonNode paused = read(body).path("paused");
    if (!paused.isBoolean()) throw new IllegalArgumentException("paused must be true or false");
    resettables.forEach(paused.booleanValue() ? TestResettable::pause : TestResettable::resume);
  }

  @ExceptionHandler({IllegalArgumentException.class, JacksonException.class})
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  Map<String, String> badRequest(Exception e) {
    return Map.of("error", e instanceof IllegalArgumentException ? e.getMessage() : "Not valid JSON");
  }

  private JsonNode read(String body) {
    return json.readTree(body == null || body.isBlank() ? "{}" : body);
  }

  private static String text(JsonNode node, String name) {
    if (!node.isString()) throw new IllegalArgumentException(name + " must be text");
    return node.stringValue();
  }
}
