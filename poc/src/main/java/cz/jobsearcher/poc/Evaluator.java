package cz.jobsearcher.poc;

import cz.jobsearcher.websites.CandidateAttempt;
import cz.jobsearcher.websites.MatchStatus;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Joins pipeline results with ground truth and classifies every company. */
public final class Evaluator {
  private Evaluator() {}

  public record Classified(
      ResultRow row,
      Truth truth,
      boolean naturalPerson,
      int minEmployees,
      Outcome outcome,
      String name) {
    public MatchStatus status() {
      return row.result().status();
    }
  }

  public record Evaluation(List<Classified> items, int unlabelled) {
    public Evaluation filter(java.util.function.Predicate<Classified> keep) {
      return new Evaluation(items.stream().filter(keep).toList(), unlabelled);
    }
  }

  /** Lower bound of the employee band named by its RES label; 0 if unknown. */
  static int minEmployees(String bandLabel) {
    return cz.jobsearcher.companies.EmployeeBand.all().stream()
        .filter(b -> b.label().equals(bandLabel))
        .mapToInt(cz.jobsearcher.companies.EmployeeBand::min)
        .findFirst()
        .orElse(0);
  }

  /** All domains regarded as the same site as {@code website}, given recorded redirects. */
  static Set<String> equivalents(String website, List<CandidateAttempt> candidates) {
    var set = new HashSet<String>();
    String base = DomainKey.of(website);
    if (base == null) {
      return set;
    }
    set.add(base);
    boolean grew = true;
    while (grew) {
      grew = false;
      for (CandidateAttempt a : candidates) {
        String from = DomainKey.of(a.domain());
        String to = DomainKey.of(a.redirectedToDomain());
        if (from == null || to == null) {
          continue;
        }
        if (set.contains(from) && set.add(to)) {
          grew = true;
        }
        if (set.contains(to) && set.add(from)) {
          grew = true;
        }
      }
    }
    return set;
  }

  public static boolean sameSite(
      String resultSite, String truthSite, List<CandidateAttempt> cands) {
    String t = DomainKey.of(truthSite);
    return t != null && equivalents(resultSite, cands).contains(t);
  }

  /** True if the result is the same site as any of the truth sites. */
  public static boolean sameSiteAny(
      String resultSite, List<String> truthSites, List<CandidateAttempt> cands) {
    return truthSites.stream().anyMatch(t -> sameSite(resultSite, t, cands));
  }

  public static Outcome classify(ResultRow row, Truth truth) {
    if (truth.status() == Truth.Status.UNSURE) {
      return Outcome.UNSURE;
    }
    var r = row.result();
    boolean gave = r.status() != MatchStatus.NOT_FOUND && r.website() != null;
    if (truth.status() == Truth.Status.NONE) {
      return gave ? Outcome.WRONG : Outcome.TRUE_NEGATIVE;
    }
    if (!gave) {
      return Outcome.MISSED;
    }
    return sameSiteAny(r.website(), truth.websites(), r.candidates())
        ? Outcome.CORRECT
        : Outcome.WRONG;
  }

  public static Evaluation evaluate(
      List<ResultRow> rows, Map<String, Truth> truth, Map<String, SampleRow> sample) {
    var items = new ArrayList<Classified>();
    int unlabelled = 0;
    for (ResultRow row : rows) {
      Truth t = truth.get(row.result().ico());
      if (t == null) {
        unlabelled++;
        continue;
      }
      SampleRow s = sample.get(row.result().ico());
      items.add(
          new Classified(
              row,
              t,
              s != null && s.naturalPerson(),
              s == null ? 0 : minEmployees(s.band()),
              classify(row, t),
              row.result().name()));
    }
    return new Evaluation(items, unlabelled);
  }
}
