package cz.jobsearcher.app.ui;

import cz.jobsearcher.app.AppProperties;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Builds the offers page: filters, grouping by tier, the "new" badges and the reason lines. */
@Service
class OfferService {
  static final String SORT_NEWEST = "nove";

  /**
   * The filters of the offers page.
   *
   * @param query text over title and employer
   * @param towns selected municipality codes (empty = all)
   * @param allWork true for "Práce: všechna" (shows tier 9 too)
   * @param minWage monthly wage the job's larger wage value must reach (null = no filter)
   * @param newest true for one flat list, newest first
   * @param onlyNew only jobs first seen after the previous visit
   * @param employer an employer's ICO, or null
   * @param education the highest required education to show (null = any); jobs with no stated
   *     requirement always pass
   */
  record Filter(
      String query,
      Set<String> towns,
      boolean allWork,
      Integer minWage,
      boolean newest,
      boolean onlyNew,
      String employer,
      EducationLevel education) {
    /** How many of the five filter panels differ from their default (the "Filtry (2)" button). */
    int activeFilters() {
      return (towns.isEmpty() ? 0 : 1)
          + (allWork ? 1 : 0)
          + (minWage == null ? 0 : 1)
          + (newest ? 1 : 0)
          + (education == null ? 0 : 1);
    }
  }

  record Row(
      JobRow job,
      boolean fresh,
      String wage,
      String posted,
      String line,
      String reason,
      String similar) {
    public boolean isSaved() {
      return "saved".equals(job.reviewState());
    }

    public boolean isApplied() {
      return "applied".equals(job.reviewState());
    }
  }

  record Group(String label, List<Row> rows) {}

  /** The offers page. {@code newCount} is -1 (banner hidden) when there is no previous visit. */
  record Offers(List<Group> groups, int total, int newCount, String previousVisit) {}

  record Counts(int saved, int applied, int hidden) {}

  private final JobRepository repo;
  private final AppProperties.Ui ui;
  private final Clock clock;

  OfferService(JobRepository repo, AppProperties properties, Clock clock) {
    this.repo = repo;
    this.ui = properties.ui();
    this.clock = clock;
  }

  Counts counts(List<JobRow> all) {
    return new Counts(
        (int) all.stream().filter(j -> "saved".equals(j.reviewState())).count(),
        (int) all.stream().filter(j -> "applied".equals(j.reviewState())).count(),
        (int) all.stream().filter(JobRow::hidden).count());
  }

  /** The main page. */
  Offers offers(List<JobRow> all, Filter f, Visit visit) {
    List<JobRow> pool = all.stream().filter(j -> !j.hidden() && passes(j, f)).toList();
    Instant prev = visit.previous();
    List<JobRow> shown = pool;
    int newCount = 0;
    if (prev != null) {
      newCount = (int) pool.stream().filter(j -> j.firstSeenAt().isAfter(prev)).count();
      if (f.onlyNew()) {
        shown = pool.stream().filter(j -> j.firstSeenAt().isAfter(prev)).toList();
      }
    }
    Comparator<JobRow> byDate = newestFirst();
    Map<String, List<Row>> byLabel = new LinkedHashMap<>();
    if (f.newest()) {
      byLabel.put(
          "",
          shown.stream().sorted(byDate).map(j -> row(j, all, prev)).collect(Collectors.toList()));
    } else {
      for (int tier : new int[] {1, 2, 3, 9}) {
        List<Row> rows =
            shown.stream()
                .filter(j -> j.tier() == tier)
                .sorted(byDate)
                .map(j -> row(j, all, prev))
                .toList();
        if (!rows.isEmpty()) {
          byLabel.put(tierLabel(tier), rows);
        }
      }
    }
    var groups = new ArrayList<Group>();
    byLabel.forEach((label, rows) -> groups.add(new Group(label, rows)));
    String prevText = prev == null ? null : Czech.shortDate(prev, clock.getZone());
    return new Offers(groups, shown.size(), prev == null ? -1 : newCount, prevText);
  }

  /** A tab listing the jobs in one review state, newest first, ungrouped. */
  List<Row> tab(List<JobRow> all, String state, Visit visit) {
    return all.stream()
        .filter(j -> state.equals(j.reviewState()))
        .sorted(newestFirst())
        .map(j -> row(j, all, visit.previous()))
        .toList();
  }

  private String tierLabel(int tier) {
    return switch (tier) {
      case 1 -> ui.languageGroupLabel();
      case 3 -> "Další kancelářské pozice";
      case 9 -> "Ostatní pozice";
      default -> "Další nabídky";
    };
  }

  private static Comparator<JobRow> newestFirst() {
    return Comparator.comparing(
            JobRow::postedAt, Comparator.nullsLast(Comparator.<LocalDate>reverseOrder()))
        .thenComparing(Comparator.comparingLong(JobRow::jobId).reversed());
  }

  static boolean passes(JobRow j, Filter f) {
    if (!f.allWork() && j.tier() == 9) {
      return false;
    }
    if (f.employer() != null && !f.employer().equals(j.employerIco())) {
      return false;
    }
    if (!f.towns().isEmpty() && !f.towns().contains(j.townCode())) {
      return false;
    }
    if (f.query() != null && !f.query().isBlank()) {
      String hay = Czech.fold(j.title() + " " + (j.employer() == null ? "" : j.employer()));
      for (String word : Czech.fold(f.query()).trim().split("\\s+")) {
        if (!hay.contains(word)) {
          return false;
        }
      }
    }
    if (f.minWage() != null) {
      BigDecimal max = Czech.monthlyMax(j.wageFrom(), j.wageTo(), j.wageUnit());
      if (max == null || max.compareTo(BigDecimal.valueOf(f.minWage())) < 0) {
        return false;
      }
    }
    if (f.education() != null) {
      EducationLevel required = EducationLevel.ofCode(j.education());
      if (required != null && required.compareTo(f.education()) > 0) {
        return false;
      }
    }
    return true;
  }

  Row row(JobRow j, List<JobRow> all, Instant previous) {
    boolean isNew = previous != null && j.firstSeenAt().isAfter(previous);
    var line = new ArrayList<String>();
    line.add(j.employer());
    line.add(j.townName());
    if (j.places() != null && j.places() > 1) {
      line.add(Czech.vacancies(j.places()));
    }
    line.add(Codes.education(j.education()));
    line.add(Codes.contracts(j.employment()));
    String reason = j.tier() == 1 ? reason(j) : null;
    return new Row(
        j,
        isNew,
        Czech.wage(j.wageFrom(), j.wageTo(), j.wageUnit()),
        Czech.shortDate(j.postedAt()),
        Czech.join(" · ", line),
        reason,
        similar(j, all));
  }

  /** The reason line of a language-group row, in words. */
  String reason(JobRow j) {
    String name = ui.languageName();
    String text;
    if (j.newestMentionsLanguage()) {
      text = name + " uvedena v inzerátu";
    } else if (j.languagePostedAt() != null) {
      text =
          "Pozor: "
              + Czech.lowerFirst(name)
              + " uvedena jen ve starším inzerátu ("
              + Czech.shortDate(j.languagePostedAt())
              + "), novější ji neuvádí";
    } else {
      text = "Pozor: " + Czech.lowerFirst(name) + " už není v žádném aktuálním inzerátu uvedena";
    }
    if (j.technical()) {
      text += " · Pozor: podle Úřadu práce spíš technická práce";
    } else if (j.manual()) {
      text += " · Pozor: podle Úřadu práce spíš manuální práce";
    }
    return text;
  }

  /**
   * The title of another open job of the same employer and town with the same starting wage and the
   * same CZ-ISCO major group (first digit); never when either code is missing.
   */
  private static String similar(JobRow j, List<JobRow> all) {
    if (j.employerIco() == null
        || j.wageFrom() == null
        || j.townCode() == null
        || j.czIsco() == null
        || j.czIsco().isEmpty()) {
      return null;
    }
    return all.stream()
        .filter(o -> o.jobId() != j.jobId() && !o.hidden())
        .filter(o -> j.employerIco().equals(o.employerIco()))
        .filter(o -> j.townCode().equals(o.townCode()))
        .filter(o -> o.wageFrom() != null && o.wageFrom().compareTo(j.wageFrom()) == 0)
        .filter(o -> o.czIsco() != null && !o.czIsco().isEmpty())
        .filter(o -> o.czIsco().charAt(0) == j.czIsco().charAt(0))
        .filter(o -> !o.title().equalsIgnoreCase(j.title()))
        .min(newestFirst())
        .map(o -> "Podobná nabídka stejné firmy: " + o.title())
        .orElse(null);
  }
}
