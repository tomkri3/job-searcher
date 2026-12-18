package cz.jobsearcher.poc;

import cz.jobsearcher.poc.Evaluator.Classified;
import cz.jobsearcher.poc.Evaluator.Evaluation;
import cz.jobsearcher.websites.MatchMethod;
import cz.jobsearcher.websites.MatchStatus;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/** Renders the evaluation as Markdown. */
public final class Report {
  private Report() {}

  public static String render(Evaluation ev, RunInfo run) {
    return render(ev, run, 10, true);
  }

  /**
   * @param searchMinEmployees / skipNatural: who is eligible for a live search (for the "would need
   *     a search" metric)
   */
  public static String render(
      Evaluation ev, RunInfo run, int searchMinEmployees, boolean skipNatural) {
    var sb = new StringBuilder();
    List<Classified> items = ev.items();
    Metrics m = Metrics.of(items);
    sb.append("# Website matching PoC: validation report\n\n");
    sb.append("Companies evaluated: ").append(items.size());
    sb.append(" (without ground truth, skipped: ").append(ev.unlabelled()).append(")\n\n");

    sb.append("## Headline metrics\n\n");
    sb.append("| Metric | Value |\n|---|---|\n");
    sb.append("| Companies whose truth has a site | ").append(m.truthHasSite()).append(" |\n");
    sb.append("| Confirmed match rate (correct CONFIRMED / truth has site) | ")
        .append(m.confirmedMatchRate())
        .append(" |\n");
    sb.append("| False-match rate among CONFIRMED | ")
        .append(m.falseMatchConfirmed())
        .append(" |\n");
    sb.append("| False-match rate among UNVERIFIED | ")
        .append(m.falseMatchUnverified())
        .append(" |\n");
    sb.append("| Coverage (any correct / truth has site) | ").append(m.coverage()).append(" |\n\n");

    sb.append("## Outcome counts\n\n");
    sb.append("| Class | Count |\n|---|---|\n");
    sb.append("| correct | ").append(m.correct()).append(" |\n");
    sb.append("| wrong | ").append(m.wrong()).append(" |\n");
    sb.append("| missed | ").append(m.missed()).append(" |\n");
    sb.append("| true negative | ").append(m.trueNegative()).append(" |\n");
    sb.append("| unsure (excluded from rates) | ").append(m.unsure()).append(" |\n\n");

    sb.append("## By method and status\n\n");
    sb.append(
        "| Method | Status | Companies | Correct | Wrong | Unsure |\n|---|---|---|---|---|---|\n");
    for (MatchMethod method :
        List.of(MatchMethod.DOMAIN_GUESS, MatchMethod.SOURCE, MatchMethod.SEARCH)) {
      for (MatchStatus status : List.of(MatchStatus.CONFIRMED, MatchStatus.UNVERIFIED)) {
        List<Classified> g =
            items.stream()
                .filter(c -> c.status() == status && c.row().result().method() == method)
                .toList();
        sb.append(
            String.format(
                Locale.ROOT,
                "| %s | %s | %d | %d | %d | %d |%n",
                method,
                status,
                g.size(),
                count(g, Outcome.CORRECT),
                count(g, Outcome.WRONG),
                count(g, Outcome.UNSURE)));
      }
    }
    List<Classified> nf = items.stream().filter(c -> c.status() == MatchStatus.NOT_FOUND).toList();
    long skippedBudget = nf.stream().filter(c -> c.row().searchSkippedBudget()).count();
    sb.append(
        String.format(
            Locale.ROOT,
            "| (none) | NOT_FOUND | %d | missed: %d | true negative: %d | unsure: %d |%n",
            nf.size(),
            count(nf, Outcome.MISSED),
            count(nf, Outcome.TRUE_NEGATIVE),
            count(nf, Outcome.UNSURE)));
    sb.append('\n');

    sb.append("## Search need (free methods did not CONFIRM)\n\n");
    long allNeed = items.stream().filter(c -> c.status() != MatchStatus.CONFIRMED).count();
    List<Classified> eligible =
        items.stream()
            .filter(
                c -> c.minEmployees() >= searchMinEmployees && !(skipNatural && c.naturalPerson()))
            .toList();
    long eligNeed = eligible.stream().filter(c -> c.status() != MatchStatus.CONFIRMED).count();
    sb.append("| Group | Companies | Not CONFIRMED (would need a search) |\n|---|---|---|\n");
    sb.append("| all companies | ").append(items.size()).append(" | ");
    sb.append(new Rate((int) allNeed, items.size())).append(" |\n");
    sb.append("| search-eligible (").append(searchMinEmployees).append("+ employees");
    sb.append(skipNatural ? ", legal entities" : "").append(") | ").append(eligible.size());
    sb.append(" | ").append(new Rate((int) eligNeed, eligible.size())).append(" |\n\n");

    sb.append("## Results by method, source and evidence type\n\n");
    sb.append("| Method | Source | Evidence | Status | Companies | Correct | Wrong | Unsure |\n");
    sb.append("|---|---|---|---|---|---|---|---|\n");
    var groups = new java.util.TreeMap<String, List<Classified>>();
    for (Classified c : items) {
      if (c.status() == MatchStatus.NOT_FOUND) {
        continue;
      }
      var r = c.row().result();
      String key =
          String.join(
              "|",
              String.valueOf(r.method()),
              r.sourceName() == null ? "-" : r.sourceName(),
              r.evidenceType() == null ? "-" : r.evidenceType().name(),
              String.valueOf(r.status()));
      groups.computeIfAbsent(key, k -> new java.util.ArrayList<>()).add(c);
    }
    groups.forEach((k, g) ->
        sb.append(
            String.format(
                Locale.ROOT,
                "| %s | %d | %d | %d | %d |%n",
                k.replace("|", " | "),
                g.size(),
                count(g, Outcome.CORRECT),
                count(g, Outcome.WRONG),
                count(g, Outcome.UNSURE))));
    sb.append('\n');

    sb.append("## Search budget\n\n");
    sb.append("Companies where the search step was refused (search skipped, budget used up): ")
        .append(items.stream().filter(c -> c.row().searchSkippedBudget()).count())
        .append(", of which NOT_FOUND: ")
        .append(skippedBudget)
        .append(
            ". These are not real \"no result\" cases: a rerun with more budget would search them.\n\n");

    sb.append("## By company type\n\n");
    sb.append(
        "| Type | Companies | Correct | Wrong | Missed | True neg. | Unsure | Confirmed match rate | False match (CONFIRMED) | False match (UNVERIFIED) | Coverage |\n");
    sb.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
    typeRow(sb, "legal entity", items, c -> !c.naturalPerson());
    typeRow(sb, "natural person", items, Classified::naturalPerson);
    sb.append('\n');

    sb.append("## Cost\n\n");
    double n = Math.max(1, items.size());
    sb.append(
        String.format(
            Locale.ROOT,
            "- Average page fetches per company: %.1f%n- Average live searches per company (recorded): %.2f%n- Average search cache hits per company: %.2f%n",
            items.stream().mapToInt(c -> c.row().result().httpFetches()).sum() / n,
            items.stream().mapToInt(c -> c.row().result().searches()).sum() / n,
            items.stream().mapToInt(c -> c.row().result().searchCacheHits()).sum() / n));
    if (run != null) {
      sb.append("- Total wall time of the match run: ")
          .append(formatDuration(run.wallMillis()))
          .append('\n');
      sb.append("- Search enabled: ")
          .append(run.searchEnabled() ? "yes" : "NO (no API key)")
          .append('\n');
      sb.append("- Live Brave queries used in that run: ")
          .append(run.liveQueriesUsed())
          .append(" of budget ")
          .append(run.searchBudget())
          .append('\n');
    } else {
      sb.append("- Run info (wall time, budget) not available.\n");
    }
    sb.append("- Live searches recorded across these results: ")
        .append(items.stream().mapToInt(c -> c.row().result().searches()).sum())
        .append(", search cache hits: ")
        .append(items.stream().mapToInt(c -> c.row().result().searchCacheHits()).sum())
        .append("\n\n");

    sb.append("## Wrong and missed\n\n");
    sb.append(
        "| IČO | Name | Class | Status | Pipeline site | Truth site | Notes |\n|---|---|---|---|---|---|---|\n");
    for (Classified c : items) {
      if (c.outcome() == Outcome.WRONG || c.outcome() == Outcome.MISSED) {
        sb.append(
            String.format(
                Locale.ROOT,
                "| %s | %s | %s | %s | %s | %s | %s |%n",
                c.row().result().ico(),
                cell(c.name()),
                c.outcome().name().toLowerCase(Locale.ROOT),
                c.status() + (c.row().searchSkippedBudget() ? " (search skipped, budget)" : ""),
                cell(c.row().result().website()),
                cell(String.join(" ; ", c.truth().websites())),
                cell(c.truth().notes())));
      }
    }
    return sb.toString();
  }

  /** Per-metric deltas against a baseline, and the companies whose class changed. */
  public static String renderComparison(
      Evaluation now, Evaluation base, String nowLabel, String baseLabel) {
    var sb = new StringBuilder();
    Metrics a = Metrics.of(base.items());
    Metrics b = Metrics.of(now.items());
    sb.append("## Comparison: ").append(nowLabel).append(" vs ").append(baseLabel).append("\n\n");
    sb.append("| Metric | ")
        .append(baseLabel)
        .append(" | ")
        .append(nowLabel)
        .append(" | Delta |\n");
    sb.append("|---|---|---|---|\n");
    rateRow(sb, "Confirmed match rate", a.confirmedMatchRate(), b.confirmedMatchRate());
    rateRow(sb, "False-match rate (CONFIRMED)", a.falseMatchConfirmed(), b.falseMatchConfirmed());
    rateRow(
        sb, "False-match rate (UNVERIFIED)", a.falseMatchUnverified(), b.falseMatchUnverified());
    rateRow(sb, "Coverage", a.coverage(), b.coverage());
    countRow(sb, "correct", a.correct(), b.correct());
    countRow(sb, "wrong", a.wrong(), b.wrong());
    countRow(sb, "missed", a.missed(), b.missed());
    countRow(sb, "true negative", a.trueNegative(), b.trueNegative());
    countRow(sb, "unsure", a.unsure(), b.unsure());
    sb.append("\n### Changed classifications\n\n");
    var baseByIco = new java.util.HashMap<String, Classified>();
    base.items().forEach(c -> baseByIco.put(c.row().result().ico(), c));
    int changed = 0;
    sb.append(
        "| IČO | Name | Was | Now | Pipeline site (was) | Pipeline site (now) |\n|---|---|---|---|---|---|\n");
    for (Classified c : now.items()) {
      Classified old = baseByIco.get(c.row().result().ico());
      if (old != null && old.outcome() != c.outcome()) {
        changed++;
        sb.append(
            String.format(
                Locale.ROOT,
                "| %s | %s | %s (%s) | %s (%s) | %s | %s |%n",
                c.row().result().ico(),
                cell(c.name()),
                label(old.outcome()),
                old.status(),
                label(c.outcome()),
                c.status(),
                cell(old.row().result().website()),
                cell(c.row().result().website())));
      }
    }
    sb.append("\n").append(changed).append(" companies changed class.\n");
    return sb.toString();
  }

  private static String label(Outcome o) {
    return o.name().toLowerCase(Locale.ROOT).replace('_', ' ');
  }

  private static void rateRow(StringBuilder sb, String name, Rate before, Rate after) {
    String delta =
        before.value().isPresent() && after.value().isPresent()
            ? String.format(
                Locale.ROOT,
                "%+.1f pp",
                (after.value().getAsDouble() - before.value().getAsDouble()) * 100)
            : "n/a";
    sb.append("| ").append(name).append(" | ").append(before).append(" | ").append(after);
    sb.append(" | ").append(delta).append(" |\n");
  }

  private static void countRow(StringBuilder sb, String name, int before, int after) {
    sb.append(
        String.format(
            Locale.ROOT, "| %s | %d | %d | %+d |%n", name, before, after, after - before));
  }

  private static void typeRow(
      StringBuilder sb, String label, List<Classified> all, Predicate<Classified> p) {
    List<Classified> g = all.stream().filter(p).toList();
    Metrics m = Metrics.of(g);
    sb.append(
        String.format(
            Locale.ROOT,
            "| %s | %d | %d | %d | %d | %d | %d | %s | %s | %s | %s |%n",
            label,
            g.size(),
            m.correct(),
            m.wrong(),
            m.missed(),
            m.trueNegative(),
            m.unsure(),
            m.confirmedMatchRate(),
            m.falseMatchConfirmed(),
            m.falseMatchUnverified(),
            m.coverage()));
  }

  private static long count(List<Classified> g, Outcome o) {
    return g.stream().filter(c -> c.outcome() == o).count();
  }

  private static String cell(String s) {
    return s == null ? "" : s.replace("|", "/").replace("\n", " ");
  }

  static String formatDuration(long millis) {
    Duration d = Duration.ofMillis(millis);
    return String.format(
        Locale.ROOT, "%dh %02dm %02ds", d.toHours(), d.toMinutesPart(), d.toSecondsPart());
  }
}
