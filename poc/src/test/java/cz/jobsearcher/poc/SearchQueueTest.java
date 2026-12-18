package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.websites.CompanyRef;
import cz.jobsearcher.websites.FetchResult;
import cz.jobsearcher.websites.MatchCache;
import cz.jobsearcher.websites.MatchMethod;
import cz.jobsearcher.websites.MatchResult;
import cz.jobsearcher.websites.MatchStatus;
import cz.jobsearcher.websites.RawResponseCapture;
import cz.jobsearcher.websites.SearchHit;
import cz.jobsearcher.websites.SearchProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** No network: fake search provider and fake page fetcher only. */
class SearchQueueTest {
  @TempDir Path dir;

  private static Company company(String ico, String katpo) {
    return new Company(
        ico,
        "Firma " + ico,
        "112",
        "s.r.o.",
        false,
        katpo,
        0,
        null,
        "",
        "",
        "",
        "Lhotka",
        "Dlouhá 1, 12345 Lhotka",
        "12345",
        "");
  }

  private static ResultRow row(String ico, MatchStatus st, boolean skipped) {
    return new ResultRow(
        new MatchResult(
            ico, "Firma " + ico, null, st, MatchMethod.NONE, null, List.of(), 0, 0, 0, false),
        1,
        skipped,
        null);
  }

  @Test
  void queueOrderIsSkippedOriginalsThenFreshByBandDescendingThenIco() {
    Map<String, Company> companies = new HashMap<>();
    for (String[] c :
        new String[][] {
          {"00000010", "210"},
          {"00000011", "210"},
          {"00000012", "340"},
          {"00000013", "230"},
          {"00000014", "210"},
          {"00000015", "230"}
        }) {
      companies.put(c[0], company(c[0], c[1]));
    }
    var original =
        List.of(
            row("00000010", MatchStatus.NOT_FOUND, true),
            row("00000011", MatchStatus.NOT_FOUND, false));
    var fresh =
        List.of(
            row("00000015", MatchStatus.NOT_FOUND, false),
            row("00000014", MatchStatus.UNVERIFIED, false),
            row("00000013", MatchStatus.NOT_FOUND, false),
            row("00000012", MatchStatus.NOT_FOUND, false),
            row("00000011", MatchStatus.CONFIRMED, false));
    var q =
        SearchQueue.build(
            original,
            fresh,
            companies,
            Set.of("00000010", "00000012", "00000013", "00000014", "00000015"));
    assertThat(q)
        .extracting(SearchQueue.Entry::ico)
        .containsExactly("00000010", "00000012", "00000013", "00000015", "00000014");
    assertThat(q.get(0).reason()).isEqualTo(SearchQueue.REASON_SKIPPED);
    assertThat(q.get(1).reason()).isEqualTo(SearchQueue.REASON_FRESH);
    Path f = dir.resolve("q.csv");
    SearchQueue.write(f, q);
    assertThat(SearchQueue.read(f)).isEqualTo(q);
  }

  @Test
  void liveRunSearchesTheQueueInOrderCappedAtBudgetAndKeepsRawBodies() throws Exception {
    List<String> queried = new ArrayList<>();
    SearchProvider fake =
        new SearchProvider() {
          public String name() {
            return "fake";
          }

          public List<SearchHit> search(String q) {
            queried.add(q);
            RawResponseCapture.set("{\"raw\":\"" + queried.size() + "\"}");
            return List.of();
          }
        };
    var queue = new ArrayList<CompanyRef>();
    for (int i = 1; i <= 5; i++) {
      queue.add(new CompanyRef("0000000" + i, "Firma Cislo" + i + " s.r.o."));
    }
    assertThat(PocMain.liveSearchBudget(List.of("match", "--queue", "q.csv"))).isZero();
    int budget =
        PocMain.liveSearchBudget(List.of("match", "--queue", "q.csv", "--live-search-budget", "3"));
    var search = new BudgetedSearchProvider(fake, budget);
    var runner =
        new MatchRunner(
            label -> url -> new FetchResult.Failed("offline"),
            search,
            new MatchCache(dir),
            host -> false,
            1,
            r -> true,
            List.of());
    var rows = runner.run(queue);
    assertThat(queried).hasSize(3);
    for (int i = 0; i < 3; i++) {
      assertThat(queried.get(i)).startsWith("0000000" + (i + 1));
    }
    assertThat(search.used()).isEqualTo(3);
    assertThat(rows.get(3).searchSkippedBudget()).isTrue();
    assertThat(rows.get(4).searchSkippedBudget()).isTrue();
    // every live response is on disk with its raw body
    try (Stream<Path> files = Files.walk(dir.resolve("search"))) {
      List<Path> cached = files.filter(Files::isRegularFile).toList();
      assertThat(cached).hasSize(3);
      for (Path p : cached) {
        assertThat(Files.readString(p)).contains("raw");
      }
    }
  }
}
