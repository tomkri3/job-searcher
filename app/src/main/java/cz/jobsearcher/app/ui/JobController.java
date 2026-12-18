package cz.jobsearcher.app.ui;

import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/** The job page and the review state changes (plain form POSTs that redirect back). */
@Controller
class JobController {
  private static final Set<String> STATES = Set.of("saved", "applied", "hidden");
  private static final int MAX_NOTE = 4000;

  private final DetailService details;
  private final JobRepository repo;

  JobController(DetailService details, JobRepository repo) {
    this.details = details;
    this.repo = repo;
  }

  @GetMapping("/nabidka/{id}")
  String detail(@PathVariable long id, Model model) {
    var d =
        details
            .detail(id)
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Nabídka nenalezena"));
    model.addAttribute("d", d);
    model.addAttribute("tab", "");
    return "detail";
  }

  /** Sets the state, or clears it when the job already has it (the buttons toggle). */
  @PostMapping("/nabidka/{id}/stav")
  String state(
      @PathVariable long id,
      @RequestParam("stav") String state,
      @RequestParam(name = "zpet", required = false) String back) {
    if (!STATES.contains(state) || !repo.jobExists(id)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    boolean same = repo.state(id).filter(state::equals).isPresent();
    repo.setState(id, same ? null : state);
    return "redirect:" + safeBack(back, "/nabidka/" + id);
  }

  @PostMapping("/nabidka/{id}/poznamka")
  String note(
      @PathVariable long id,
      @RequestParam(name = "poznamka", defaultValue = "") String note,
      @RequestParam(name = "zpet", required = false) String back) {
    if (!repo.jobExists(id)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    String clean = note.strip();
    if (clean.length() > MAX_NOTE) {
      clean = clean.substring(0, MAX_NOTE);
    }
    repo.setNote(id, clean.isEmpty() ? null : clean);
    return "redirect:" + safeBack(back, "/nabidka/" + id);
  }

  /** A same-site path only: starts with a single slash, no backslash, no control characters. */
  static String safeBack(String back, String fallback) {
    if (back == null
        || !back.startsWith("/")
        || back.startsWith("//")
        || back.contains("\\")
        || back.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
      return fallback;
    }
    return back;
  }
}
