package demo.reports.support;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The web app's own routes. Listed one by one, so an unknown path is still a 404. */
@Controller
class WebPages {
  @GetMapping({"/login", "/deals", "/periods", "/reports"})
  String page() {
    return "forward:/index.html";
  }
}
