package cz.jobsearcher.app.ui;

import cz.jobsearcher.app.geo.GeoService;
import cz.jobsearcher.app.imports.ImportService;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Plain operator page; not linked from the menu. */
@Controller
class AdminController {
  private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("d. M. yyyy HH:mm");

  /** Texts of the redirect codes; anything else shows nothing. */
  private static final java.util.Map<String, String> NOTICES =
      java.util.Map.of(
          "spusteno", "Import byl spuštěn na pozadí. Výsledek se objeví v tabulce níže.",
          "bezi", "Import už běží.",
          "vypnuto", "Import je vypnutý (JOBSEARCHER_IMPORT_ENABLED).",
          "nenastaveno",
              "Import nelze spustit: chybí soukromá konfigurace (JOBSEARCHER_PRIVATE_CONFIG).",
          "souradnice", "Doplňování souřadnic běží na pozadí.",
          "souradnice-bezi", "Souřadnice se už doplňují.",
          "souradnice-vypnuto", "Doplňování souřadnic je vypnuté (JOBSEARCHER_IMPORT_ENABLED).");

  record RunView(JobRepository.CrawlRun run, String started, String finished) {}

  private final JobRepository repo;
  private final Clock clock;
  private final ImportService importer;
  private final GeoService geo;

  AdminController(JobRepository repo, Clock clock, ImportService importer, GeoService geo) {
    this.repo = repo;
    this.clock = clock;
    this.importer = importer;
    this.geo = geo;
  }

  /** Starts the geocoder in the background: fills in the missing map points. */
  @PostMapping("/admin/souradnice")
  String startGeocoder() {
    String code =
        switch (geo.startManual()) {
          case STARTED -> "souradnice";
          case ALREADY_RUNNING -> "souradnice-bezi";
          case DISABLED -> "souradnice-vypnuto";
        };
    return "redirect:/admin?import=" + code;
  }

  /**
   * Starts a manual import in the background; the session and same-origin checks are the filter's.
   */
  @PostMapping("/admin/import")
  String startImport() {
    var outcome = importer.startManual();
    String code =
        switch (outcome.status()) {
          case STARTED -> "spusteno";
          case ALREADY_RUNNING -> "bezi";
          case DISABLED -> "vypnuto";
          default -> "nenastaveno";
        };
    return "redirect:/admin?import=" + code;
  }

  @GetMapping("/admin")
  String admin(@RequestParam(name = "import", required = false) String notice, Model model) {
    model.addAttribute("notice", NOTICES.get(notice == null ? "" : notice));
    model.addAttribute("importEnabled", importer.enabled());
    model.addAttribute("importRunning", importer.isRunning());
    model.addAttribute("geoRunning", geo.isRunning());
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
