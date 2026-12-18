package cz.jobsearcher.poc;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.EmployeeBand;
import cz.jobsearcher.websites.MatchStatus;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The ordered list of companies a live search pass should cover. */
public final class SearchQueue {

  /** One queue line. */
  public record Entry(String ico, String name, String band, String reason) {}

  static final List<String> HEADER = List.of("ico", "name", "band", "reason");
  static final String REASON_SKIPPED = "original sample: search skipped earlier (budget)";
  static final String REASON_FRESH = "fresh batch: free methods did not confirm";

  private SearchQueue() {}

  /**
   * (a) eligible companies of the original run whose search was skipped, in result order; then (b)
   * fresh-batch companies not CONFIRMED by free methods, by employee band descending, then IČO.
   */
  public static List<Entry> build(
      List<ResultRow> original,
      List<ResultRow> fresh,
      Map<String, Company> companies,
      Set<String> eligibleIcos) {
    var out = new ArrayList<Entry>();
    for (ResultRow r : original) {
      if (r.searchSkippedBudget() && eligibleIcos.contains(r.result().ico())) {
        out.add(entry(r, companies, REASON_SKIPPED));
      }
    }
    var freshEntries = new ArrayList<ResultRow>();
    for (ResultRow r : fresh) {
      if (r.result().status() != MatchStatus.CONFIRMED && eligibleIcos.contains(r.result().ico())) {
        freshEntries.add(r);
      }
    }
    freshEntries.sort(
        Comparator.comparingInt((ResultRow r) -> -minEmployees(r, companies))
            .thenComparing(r -> r.result().ico()));
    freshEntries.forEach(r -> out.add(entry(r, companies, REASON_FRESH)));
    return out;
  }

  private static int minEmployees(ResultRow r, Map<String, Company> companies) {
    Company c = companies.get(r.result().ico());
    return c == null ? 0 : EmployeeBand.ofCode(c.katpoCode()).min();
  }

  private static Entry entry(ResultRow r, Map<String, Company> companies, String reason) {
    Company c = companies.get(r.result().ico());
    String band = c == null ? "" : EmployeeBand.ofCode(c.katpoCode()).label();
    return new Entry(r.result().ico(), r.result().name(), band, reason);
  }

  public static void write(Path file, List<Entry> entries) {
    Csv.write(
        file,
        HEADER,
        entries.stream().map(e -> List.of(e.ico(), e.name(), e.band(), e.reason())).toList());
  }

  public static List<Entry> read(Path file) {
    return Csv.readRecords(file).stream()
        .map(m -> new Entry(m.get("ico"), m.get("name"), m.get("band"), m.get("reason")))
        .toList();
  }
}
