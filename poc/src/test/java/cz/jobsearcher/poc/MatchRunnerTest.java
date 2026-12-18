package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.websites.CompanyRef;
import cz.jobsearcher.websites.FetchResult;
import cz.jobsearcher.websites.MatchCache;
import cz.jobsearcher.websites.MatchStatus;
import cz.jobsearcher.websites.SearchHit;
import cz.jobsearcher.websites.SearchProvider;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Fake fetcher, DNS and search only: no network. */
class MatchRunnerTest {
  @TempDir Path dir;

  @Test
  void budgetExhaustionIsRecordedSeparatelyAndNotCached() {
    int[] live = {0};
    SearchProvider fake =
        new SearchProvider() {
          public String name() {
            return "fake";
          }

          public List<SearchHit> search(String q) {
            live[0]++;
            return List.of();
          }
        };
    var budgeted = new BudgetedSearchProvider(fake, 1);
    var cache = new MatchCache(dir);
    var runner =
        new MatchRunner(
            label -> url -> new FetchResult.Failed("offline"), budgeted, cache, host -> false, 1);
    var rows =
        runner.run(
            List.of(
                new CompanyRef("00000001", "Alfa s.r.o."),
                new CompanyRef("00000002", "Beta s.r.o.")));
    assertThat(live[0]).isEqualTo(1);
    assertThat(rows.get(0).searchSkippedBudget()).isFalse();
    assertThat(rows.get(0).result().searches()).isEqualTo(1);
    assertThat(rows.get(1).searchSkippedBudget()).isTrue();
    assertThat(rows.get(1).result().searches()).isZero();
    assertThat(rows.get(1).result().status()).isEqualTo(MatchStatus.NOT_FOUND);
    assertThat(cache.getResult("00000002")).isEmpty();
  }

  @Test
  void unexpectedFailureDoesNotStopTheRun() {
    var runner =
        new MatchRunner(
            label -> {
              throw new IllegalStateException("boom");
            },
            null,
            new MatchCache(dir),
            host -> false,
            2);
    var rows =
        runner.run(List.of(new CompanyRef("00000001", "A"), new CompanyRef("00000002", "B")));
    assertThat(rows).hasSize(2);
    assertThat(rows).allMatch(r -> r.error() != null);
  }

  @Test
  void zeroBudgetStillServesCachedSearches() {
    int[] live = {0};
    SearchProvider fake =
        new SearchProvider() {
          public String name() {
            return "fake";
          }

          public List<SearchHit> search(String q) {
            live[0]++;
            return List.of();
          }
        };
    var cache = new MatchCache(dir);
    // Alfa's search is cached; Beta's is not
    cache.putSearch("fake", "00000001 Alfa", List.of());
    var runner =
        new MatchRunner(
            label -> url -> new FetchResult.Failed("offline"),
            new BudgetedSearchProvider(fake, 0),
            cache,
            host -> false,
            1);
    var rows =
        runner.run(
            List.of(
                new CompanyRef("00000001", "Alfa s.r.o."),
                new CompanyRef("00000002", "Beta s.r.o.")));
    assertThat(live[0]).isZero();
    assertThat(rows.get(0).searchSkippedBudget()).isFalse();
    assertThat(rows.get(0).result().searchCacheHits()).isEqualTo(1);
    assertThat(rows.get(1).searchSkippedBudget()).isTrue();
  }
}
