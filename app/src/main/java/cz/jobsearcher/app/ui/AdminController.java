package cz.jobsearcher.app.ui;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/** Plain operator page; not linked from the menu. */
@Controller
class AdminController {
  private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("d. M. yyyy HH:mm");

  record RunView(JobRepository.CrawlRun run, String started, String finished) {}

  private final JobRepository repo;
  private final Clock clock;

  AdminController(JobRepository repo, Clock clock) {
    this.repo = repo;
    this.clock = clock;
  }

  @GetMapping("/admin")
  String admin(Model model) {
    List<RunView> runs =
        repo.lastRuns(30).stream()
            .map(r -> new RunView(r, stamp(r.started()), stamp(r.finished())))
            .toList();
    model.addAttribute("runs", runs);
    model.addAttribute("tiers", repo.jobsByTier());
    return "admin";
  }

  private String stamp(Instant i) {
    return i == null ? "" : STAMP.format(i.atZone(clock.getZone()));
  }
}
