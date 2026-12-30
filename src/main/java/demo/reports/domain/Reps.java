package demo.reports.domain;

import demo.reports.support.DomainException;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class Reps {
  private final JdbcClient jdbc;

  Reps(JdbcClient jdbc) { this.jdbc = jdbc; }

  public List<Rep> all() {
    return jdbc.sql("SELECT id, name, email FROM rep ORDER BY id COLLATE \"C\"")
        .query((rs, row) -> new Rep(rs.getString("id"), rs.getString("name"), rs.getString("email"))).list();
  }

  void require(String id, String field) {
    if (all().stream().noneMatch(rep -> rep.id().equals(id))) throw DomainException.notFound(field, "Rep", id);
  }
}
