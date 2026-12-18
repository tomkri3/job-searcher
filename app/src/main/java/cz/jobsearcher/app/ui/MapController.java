package cz.jobsearcher.app.ui;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/** The map of all offers: the page and its JSON data, with the filters of the list. */
@Controller
class MapController {
  /** One job in a popup. */
  public record MapJob(
      long id, String title, String employer, String wage, boolean fresh, int tier) {}

  /** Jobs sharing one place. {@code tier} is the best (lowest) group among them. */
  public record MapPoint(double lat, double lon, int tier, List<MapJob> jobs) {}

  public record MapGroup(int tier, String label) {}

  public record MapData(List<MapGroup> groups, List<MapPoint> points, int total, int unplaced) {}

  private final JobRepository repo;
  private final OfferService offers;
  private final Clock clock;

  MapController(JobRepository repo, OfferService offers, Clock clock) {
    this.repo = repo;
    this.offers = offers;
    this.clock = clock;
  }

  @GetMapping("/mapa")
  String page(
      @RequestParam(name = "q", required = false) String query,
      @RequestParam(name = "mesto", required = false) List<String> towns,
      @RequestParam(name = "prace", required = false) String work,
      @RequestParam(name = "mzda", required = false) String wage,
      @RequestParam(name = "razeni", required = false) String sort,
      @RequestParam(name = "nove", required = false) String onlyNew,
      @RequestParam(name = "firma", required = false) String employer,
      @RequestParam(name = "vzdelani", required = false) String education,
      HttpServletRequest request,
      Model model) {
    var filter =
        OffersController.filterOf(query, towns, work, wage, sort, onlyNew, employer, education);
    List<JobRow> all = repo.allJobs();
    var counts = offers.counts(all);
    String qs = request.getQueryString();
    model.addAttribute("tab", "mapa");
    model.addAttribute("counts", counts);
    model.addAttribute(
        "updated", repo.lastUpdate().map(i -> Czech.shortDate(i, clock.getZone())).orElse(null));
    model.addAttribute("back", request.getRequestURI() + (qs == null ? "" : "?" + qs));
    model.addAttribute("listUrl", "/" + (qs == null || qs.isBlank() ? "" : "?" + qs));
    model.addAttribute("dataUrl", "/mapa/data" + (qs == null || qs.isBlank() ? "" : "?" + qs));
    model.addAttribute("filterText", filterText(filter, repo.towns()));
    return "mapa";
  }

  @GetMapping("/mapa/data")
  @ResponseBody
  MapData data(
      @RequestParam(name = "q", required = false) String query,
      @RequestParam(name = "mesto", required = false) List<String> towns,
      @RequestParam(name = "prace", required = false) String work,
      @RequestParam(name = "mzda", required = false) String wage,
      @RequestParam(name = "nove", required = false) String onlyNew,
      @RequestParam(name = "firma", required = false) String employer,
      @RequestParam(name = "vzdelani", required = false) String education,
      HttpServletRequest request) {
    // The groups of the list are needed, so the sort order is always "best match".
    var filter =
        OffersController.filterOf(query, towns, work, wage, null, onlyNew, employer, education);
    Visit visit = (Visit) request.getAttribute(VisitInterceptor.ATTRIBUTE);
    if (visit == null) {
      visit = new Visit(null);
    }
    var page = offers.offers(repo.allJobs(), filter, visit);
    Map<Long, double[]> points = repo.jobPoints();

    List<MapGroup> groups = new ArrayList<>();
    Map<String, List<MapJob>> byPlace = new LinkedHashMap<>();
    Map<String, double[]> coordinates = new LinkedHashMap<>();
    int unplaced = 0;
    for (var g : page.groups()) {
      if (!g.rows().isEmpty()) {
        groups.add(new MapGroup(g.rows().get(0).job().tier(), g.label()));
      }
      for (var r : g.rows()) {
        double[] p = points.get(r.job().jobId());
        if (p == null) {
          unplaced++;
          continue;
        }
        String key = String.format(Locale.ROOT, "%.6f,%.6f", p[0], p[1]);
        coordinates.putIfAbsent(key, p);
        byPlace
            .computeIfAbsent(key, k -> new ArrayList<>())
            .add(
                new MapJob(
                    r.job().jobId(),
                    r.job().title(),
                    r.job().employer(),
                    r.wage(),
                    r.fresh(),
                    r.job().tier()));
      }
    }
    List<MapPoint> out = new ArrayList<>();
    byPlace.forEach((key, jobs) -> {
      double[] p = coordinates.get(key);
      int best = jobs.stream().mapToInt(MapJob::tier).min().orElse(9);
      out.add(new MapPoint(p[0], p[1], best, jobs));
    });
    return new MapData(groups, out, page.total(), unplaced);
  }

  /** The active filters in words, for the compact line above the map. */
  static String filterText(OfferService.Filter f, List<Map.Entry<String, String>> towns) {
    List<String> parts = new ArrayList<>();
    if (!f.query().isBlank()) {
      parts.add("„" + f.query() + "“");
    }
    if (!f.towns().isEmpty()) {
      List<String> names =
          towns.stream()
              .filter(t -> f.towns().contains(t.getKey()))
              .map(Map.Entry::getValue)
              .toList();
      parts.add(names.size() <= 2 ? String.join(", ", names) : names.size() + " vybraná města");
    }
    parts.add(f.allWork() ? "všechna práce" : "kancelářská práce");
    if (f.minWage() != null) {
      parts.add("mzda od " + Czech.number(java.math.BigDecimal.valueOf(f.minWage())) + " Kč");
    }
    if (f.education() != null) {
      parts.add("vzdělání " + f.education().getSummary());
    }
    if (f.onlyNew()) {
      parts.add("jen nové");
    }
    if (f.employer() != null) {
      parts.add("jedna firma");
    }
    return Czech.join(" · ", parts);
  }
}
