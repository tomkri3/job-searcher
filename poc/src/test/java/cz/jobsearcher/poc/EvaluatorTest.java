package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.poc.Evaluator.Classified;
import cz.jobsearcher.websites.CandidateAttempt;
import cz.jobsearcher.websites.CandidateOutcome;
import cz.jobsearcher.websites.MatchMethod;
import cz.jobsearcher.websites.MatchResult;
import cz.jobsearcher.websites.MatchStatus;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EvaluatorTest {

  private static ResultRow row(
      String ico, String site, MatchStatus st, MatchMethod m, List<CandidateAttempt> cands) {
    return new ResultRow(
        new MatchResult(ico, "N " + ico, site, st, m, null, cands, 4, 1, 0, false),
        10,
        false,
        null);
  }

  private static ResultRow found(String ico, String site, MatchStatus st) {
    return row(ico, site, st, MatchMethod.DOMAIN_GUESS, List.of());
  }

  private static ResultRow notFound(String ico) {
    return row(ico, null, MatchStatus.NOT_FOUND, MatchMethod.NONE, List.of());
  }

  private static Truth truth(String ico, Truth.Status s, String site) {
    return new Truth(ico, s, site, "", "");
  }

  @Test
  void domainNormalisation() {
    assertThat(DomainKey.of("https://www.Example.cz/path?x=1")).isEqualTo("example.cz");
    assertThat(DomainKey.of("example.cz")).isEqualTo("example.cz");
    assertThat(DomainKey.of("http://shop.example.cz:8080")).isEqualTo("example.cz");
    assertThat(DomainKey.of("www.example.co.uk")).isEqualTo("example.co.uk");
    assertThat(DomainKey.of("  ")).isNull();
    assertThat(DomainKey.of(null)).isNull();
  }

  @Test
  void classifiesEveryClass() {
    assertThat(
            Evaluator.classify(
                found("1", "https://www.a.cz", MatchStatus.CONFIRMED),
                truth("1", Truth.Status.FOUND, "http://a.cz/")))
        .isEqualTo(Outcome.CORRECT);
    assertThat(
            Evaluator.classify(
                found("1", "https://b.cz", MatchStatus.UNVERIFIED),
                truth("1", Truth.Status.FOUND, "a.cz")))
        .isEqualTo(Outcome.WRONG);
    assertThat(
            Evaluator.classify(
                found("1", "https://b.cz", MatchStatus.UNVERIFIED),
                truth("1", Truth.Status.NONE, "")))
        .isEqualTo(Outcome.WRONG);
    assertThat(Evaluator.classify(notFound("1"), truth("1", Truth.Status.FOUND, "a.cz")))
        .isEqualTo(Outcome.MISSED);
    assertThat(Evaluator.classify(notFound("1"), truth("1", Truth.Status.NONE, "")))
        .isEqualTo(Outcome.TRUE_NEGATIVE);
    assertThat(
            Evaluator.classify(
                found("1", "https://b.cz", MatchStatus.CONFIRMED),
                truth("1", Truth.Status.UNSURE, "")))
        .isEqualTo(Outcome.UNSURE);
  }

  @Test
  void redirectCountsAsSameSite() {
    var cands =
        List.of(
            new CandidateAttempt(
                "old.cz",
                MatchMethod.DOMAIN_GUESS,
                CandidateOutcome.CONFIRMED,
                "https://new.cz/",
                "new.cz",
                null,
                null));
    var r = row("1", "https://old.cz", MatchStatus.CONFIRMED, MatchMethod.DOMAIN_GUESS, cands);
    assertThat(Evaluator.classify(r, truth("1", Truth.Status.FOUND, "https://www.new.cz")))
        .isEqualTo(Outcome.CORRECT);
    // other direction: result is the redirect target, truth is the old domain
    var r2 = row("1", "https://new.cz", MatchStatus.CONFIRMED, MatchMethod.SEARCH, cands);
    assertThat(Evaluator.classify(r2, truth("1", Truth.Status.FOUND, "old.cz")))
        .isEqualTo(Outcome.CORRECT);
    assertThat(Evaluator.classify(r, truth("1", Truth.Status.FOUND, "other.cz")))
        .isEqualTo(Outcome.WRONG);
  }

  @Test
  void ratesAndBreakdown() {
    var rows =
        List.of(
            found("1", "https://a.cz", MatchStatus.CONFIRMED), // correct
            found("2", "https://x.cz", MatchStatus.CONFIRMED), // wrong
            found("3", "https://c.cz", MatchStatus.UNVERIFIED), // correct
            notFound("4"), // missed
            notFound("5"), // true negative
            found("6", "https://z.cz", MatchStatus.UNVERIFIED)); // unsure
    var truth =
        Map.of(
            "1", truth("1", Truth.Status.FOUND, "a.cz"),
            "2", truth("2", Truth.Status.FOUND, "b.cz"),
            "3", truth("3", Truth.Status.FOUND, "c.cz"),
            "4", truth("4", Truth.Status.FOUND, "d.cz"),
            "5", truth("5", Truth.Status.NONE, ""),
            "6", truth("6", Truth.Status.UNSURE, ""));
    var sample = Map.of("1", new SampleRow("1", "", "", "", "", true, "", "", "", "", "", ""));
    var ev = Evaluator.evaluate(rows, truth, sample);
    assertThat(ev.items()).hasSize(6);
    Metrics m = Metrics.of(ev.items());
    assertThat(m.correct()).isEqualTo(2);
    assertThat(m.wrong()).isEqualTo(1);
    assertThat(m.missed()).isEqualTo(1);
    assertThat(m.trueNegative()).isEqualTo(1);
    assertThat(m.unsure()).isEqualTo(1);
    assertThat(m.truthHasSite()).isEqualTo(4);
    assertThat(m.confirmedMatchRate()).isEqualTo(new Rate(1, 4));
    assertThat(m.falseMatchConfirmed()).isEqualTo(new Rate(1, 2));
    assertThat(m.falseMatchUnverified()).isEqualTo(new Rate(0, 1)); // unsure excluded
    assertThat(m.coverage()).isEqualTo(new Rate(2, 4));
    assertThat(ev.items().stream().filter(Classified::naturalPerson)).hasSize(1);
    assertThat(Report.render(ev, null)).contains("Headline metrics", "legal entity");
  }

  @Test
  void zeroDenominatorsAreHandled() {
    Metrics m = Metrics.of(List.of());
    assertThat(m.confirmedMatchRate().value()).isEmpty();
    assertThat(m.falseMatchConfirmed().toString()).contains("n/a");
    assertThat(new Rate(1, 4).toString()).isEqualTo("1/4 (25.0%)");
    assertThat(Report.render(new Evaluator.Evaluation(List.of(), 3), null)).contains("skipped: 3");
  }

  @Test
  void unlabelledCompaniesAreSkipped() {
    var ev = Evaluator.evaluate(List.of(notFound("9")), Map.of(), Map.of());
    assertThat(ev.items()).isEmpty();
    assertThat(ev.unlabelled()).isEqualTo(1);
  }

  @Test
  void comparisonListsDeltasAndChangedClasses() {
    var truth =
        Map.of(
            "1", truth("1", Truth.Status.FOUND, "a.cz"),
            "2", truth("2", Truth.Status.FOUND, "b.cz"));
    var v1 = List.of(found("1", "https://x.cz", MatchStatus.UNVERIFIED), notFound("2"));
    var v2 = List.of(found("1", "https://a.cz", MatchStatus.CONFIRMED), notFound("2"));
    var e1 = Evaluator.evaluate(v1, truth, Map.of());
    var e2 = Evaluator.evaluate(v2, truth, Map.of());
    String md = Report.renderComparison(e2, e1, "v2", "v1");
    assertThat(md).contains("+50.0 pp", "| 1 | N 1 | wrong (UNVERIFIED) | correct (CONFIRMED)");
    assertThat(md).contains("1 companies changed class");
  }

  @Test
  void searchNeedAndSubsetFilter() {
    var rows =
        List.of(
            found("1", "https://a.cz", MatchStatus.CONFIRMED),
            found("2", "https://b.cz", MatchStatus.UNVERIFIED),
            notFound("3"),
            notFound("4"));
    var truth =
        Map.of(
            "1", truth("1", Truth.Status.FOUND, "a.cz"),
            "2", truth("2", Truth.Status.FOUND, "b.cz"),
            "3", truth("3", Truth.Status.FOUND, "c.cz"),
            "4", truth("4", Truth.Status.FOUND, "d.cz"));
    var sample =
        Map.of(
            "1",
                new SampleRow(
                    "1", "", "", "", "", false, "10 - 19 zaměstnanců", "", "", "", "", ""),
            "2",
                new SampleRow(
                    "2", "", "", "", "", false, "10 - 19 zaměstnanců", "", "", "", "", ""),
            "3",
                new SampleRow("3", "", "", "", "", true, "10 - 19 zaměstnanců", "", "", "", "", ""),
            "4",
                new SampleRow("4", "", "", "", "", false, "6 - 9 zaměstnanců", "", "", "", "", ""));
    var ev = Evaluator.evaluate(rows, truth, sample);
    assertThat(ev.filter(c -> c.minEmployees() >= 10).items()).hasSize(3);
    String md = Report.render(ev, null, 10, true);
    // eligible = companies 1 and 2 (10+, legal entity); 2 of them... only company 2 is not
    // CONFIRMED
    assertThat(md).contains("1/2 (50.0%)").contains("3/4 (75.0%)");
    assertThat(md).contains("Results by method, source and evidence type");
  }

  @Test
  void truthWithSeveralSites() {
    var two = truth("1", Truth.Status.FOUND, "https://first-site.cz/ | https://www.second-site.sk");
    assertThat(two.websites())
        .containsExactly("https://first-site.cz/", "https://www.second-site.sk");
    // matched by the second site
    assertThat(Evaluator.classify(found("1", "https://second-site.sk", MatchStatus.CONFIRMED), two))
        .isEqualTo(Outcome.CORRECT);
    // matched by the first site
    assertThat(
            Evaluator.classify(found("1", "https://www.first-site.cz", MatchStatus.CONFIRMED), two))
        .isEqualTo(Outcome.CORRECT);
    // unrelated result is wrong
    assertThat(Evaluator.classify(found("1", "https://other.cz", MatchStatus.CONFIRMED), two))
        .isEqualTo(Outcome.WRONG);
    // single site unchanged, blank entries dropped
    var one = truth("2", Truth.Status.FOUND, "https://only.cz/");
    assertThat(one.websites()).containsExactly("https://only.cz/");
    assertThat(Evaluator.classify(found("2", "https://only.cz", MatchStatus.UNVERIFIED), one))
        .isEqualTo(Outcome.CORRECT);
    assertThat(truth("3", Truth.Status.NONE, "").websites()).isEmpty();
    assertThat(truth("4", Truth.Status.FOUND, "a.cz | | b.cz |").websites())
        .containsExactly("a.cz", "b.cz");
  }
}
