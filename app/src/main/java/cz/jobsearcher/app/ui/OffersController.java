package cz.jobsearcher.app.ui;

import cz.jobsearcher.app.AppProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The offers page and the three review tabs. */
@Controller
class OffersController {
  private final JobRepository repo;
  private final OfferService offers;
  private final Clock clock;
  private final AppProperties.Ui ui;

  OffersController(JobRepository repo, OfferService offers, Clock clock, AppProperties properties) {
    this.repo = repo;
    this.offers = offers;
    this.clock = clock;
    this.ui = properties.ui();
  }

  @GetMapping("/")
  String list(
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
    List<JobRow> all = repo.allJobs();
    Visit visit = (Visit) request.getAttribute(VisitInterceptor.ATTRIBUTE);
    var filter = filterOf(query, towns, work, wage, sort, onlyNew, employer, education);
    Set<String> selected = filter.towns();
    Integer minWage = filter.minWage();
    var page = offers.offers(all, filter, visit);
    frame(model, "nabidky", all, request);
    model.addAttribute("page", page);
    model.addAttribute("f", filter);
    model.addAttribute("filterCount", filter.activeFilters());
    model.addAttribute("educationLevels", EducationLevel.values());
    model.addAttribute(
        "educationLabel",
        filter.education() == null ? "jakékoli" : filter.education().getSummary());
    model.addAttribute("towns", repo.towns());
    model.addAttribute("townLabel", townLabel(selected, repo.towns()));
    model.addAttribute(
        "minWageShown",
        minWage == null ? "" : Czech.number(java.math.BigDecimal.valueOf(minWage)) + " Kč");
    model.addAttribute("minWageText", minWage == null ? "" : String.valueOf(minWage));
    model.addAttribute("banner", page.newCount() >= 0 && (page.newCount() > 0 || filter.onlyNew()));
    model.addAttribute("bannerText", bannerText(page));
    model.addAttribute("employerName", employerName(all, filter.employer()));
    model.addAttribute("languageName", ui.languageName());
    return "offers";
  }

  /** The list filter from the GET parameters; the map page reads them the same way. */
  static OfferService.Filter filterOf(
      String query,
      List<String> towns,
      String work,
      String wage,
      String sort,
      String onlyNew,
      String employer,
      String education) {
    return new OfferService.Filter(
        query == null ? "" : query.strip(),
        new LinkedHashSet<>(towns == null ? List.of() : towns),
        "vse".equals(work),
        parseWage(wage),
        OfferService.SORT_NEWEST.equals(sort),
        onlyNew != null && !onlyNew.isBlank(),
        employer == null || employer.isBlank() ? null : employer.strip(),
        EducationLevel.ofParam(education));
  }

  @GetMapping("/ulozene")
  String saved(HttpServletRequest request, Model model) {
    return tab("ulozene", "saved", "Uložené nabídky", request, model);
  }

  @GetMapping("/odpovezeno")
  String applied(HttpServletRequest request, Model model) {
    return tab("odpovezeno", "applied", "Odpovězené nabídky", request, model);
  }

  @GetMapping("/skryte")
  String hidden(HttpServletRequest request, Model model) {
    return tab("skryte", "hidden", "Skryté nabídky", request, model);
  }

  private String tab(
      String tab, String state, String heading, HttpServletRequest request, Model model) {
    List<JobRow> all = repo.allJobs();
    Visit visit = (Visit) request.getAttribute(VisitInterceptor.ATTRIBUTE);
    frame(model, tab, all, request);
    model.addAttribute("heading", heading);
    model.addAttribute("rows", offers.tab(all, state, visit));
    model.addAttribute("restore", state.equals("hidden"));
    return "tab";
  }

  /** The app bar: tab counts, last update, and the address to come back to after a POST. */
  private void frame(Model model, String tab, List<JobRow> all, HttpServletRequest request) {
    var counts = offers.counts(all);
    model.addAttribute("tab", tab);
    model.addAttribute("counts", counts);
    model.addAttribute(
        "updated", repo.lastUpdate().map(i -> Czech.shortDate(i, clock.getZone())).orElse(null));
    String query = request.getQueryString();
    model.addAttribute("back", request.getRequestURI() + (query == null ? "" : "?" + query));
  }

  private static String townLabel(
      Set<String> selected, List<java.util.Map.Entry<String, String>> towns) {
    if (selected.isEmpty()) {
      return "všechna";
    }
    List<String> names =
        towns.stream()
            .filter(t -> selected.contains(t.getKey()))
            .map(java.util.Map.Entry::getValue)
            .toList();
    return names.size() <= 2 ? String.join(", ", names) : names.size() + " vybraná";
  }

  private static String bannerText(OfferService.Offers page) {
    if (page.newCount() < 0) {
      return "";
    }
    return Czech.newOffers(page.newCount())
        + " od vaší poslední návštěvy ("
        + page.previousVisit()
        + ")";
  }

  private static String employerName(List<JobRow> all, String ico) {
    if (ico == null) {
      return null;
    }
    return all.stream()
        .filter(j -> ico.equals(j.employerIco()))
        .map(JobRow::employer)
        .findFirst()
        .orElse(ico);
  }

  static Integer parseWage(String s) {
    if (s == null) {
      return null;
    }
    String digits = s.replaceAll("[\\s ]", "");
    if (!digits.matches("[0-9]{1,7}") || Integer.parseInt(digits) == 0) {
      return null;
    }
    return Integer.parseInt(digits);
  }
}
