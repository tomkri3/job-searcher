package cz.jobsearcher.poc;

import cz.jobsearcher.crawler.http.CrawlerSettings;
import cz.jobsearcher.crawler.http.DefaultPoliteHttpClient;
import cz.jobsearcher.crawler.http.HostPolicy;
import cz.jobsearcher.websites.CandidateSource;
import cz.jobsearcher.websites.CompanyRef;
import cz.jobsearcher.websites.DnsChecker;
import cz.jobsearcher.websites.MatchCache;
import cz.jobsearcher.websites.MatchMethod;
import cz.jobsearcher.websites.MatchResult;
import cz.jobsearcher.websites.MatchStatus;
import cz.jobsearcher.websites.MatcherConfig;
import cz.jobsearcher.websites.PageFetcher;
import cz.jobsearcher.websites.SearchProvider;
import cz.jobsearcher.websites.WebsiteMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs the website matcher over a list of companies, in parallel, never failing as a whole. */
public final class MatchRunner {
  private static final Logger LOG = LoggerFactory.getLogger(MatchRunner.class);

  /** Creates the page fetcher for one company; closed over a fresh capped session. */
  public interface FetcherFactory extends Function<String, PageFetcher> {}

  private final FetcherFactory fetchers;
  private final BudgetedSearchProvider search; // nullable: search disabled
  private final MatchCache cache;
  private final DnsChecker dns;
  private final int concurrency;
  private final Predicate<CompanyRef> allowSearch;
  private final List<CandidateSource> sources;

  public MatchRunner(
      FetcherFactory fetchers,
      BudgetedSearchProvider search,
      MatchCache cache,
      DnsChecker dns,
      int concurrency) {
    this(fetchers, search, cache, dns, concurrency, c -> true, List.of());
  }

  public MatchRunner(
      FetcherFactory fetchers,
      BudgetedSearchProvider search,
      MatchCache cache,
      DnsChecker dns,
      int concurrency,
      Predicate<CompanyRef> allowSearch,
      List<CandidateSource> sources) {
    this.allowSearch = allowSearch;
    this.sources = sources;
    this.fetchers = fetchers;
    this.search = search;
    this.cache = cache;
    this.dns = dns;
    this.concurrency = Math.max(1, concurrency);
  }

  /** Production wiring: one capped session per company on a polite client with open host policy. */
  public static FetcherFactory crawlerFetchers(DefaultPoliteHttpClient client, int cap) {
    return label -> new CrawlerPageFetcher(client.openSession(label, cap));
  }

  public static DefaultPoliteHttpClient newClient() {
    return DefaultPoliteHttpClient.create(CrawlerSettings.defaults(), HostPolicy.open());
  }

  public List<ResultRow> run(List<CompanyRef> companies) {
    ExecutorService pool = Executors.newFixedThreadPool(concurrency);
    AtomicInteger done = new AtomicInteger();
    int total = companies.size();
    List<Future<ResultRow>> futures = new ArrayList<>();
    for (CompanyRef c : companies) {
      futures.add(
          pool.submit(() -> {
            ResultRow row = one(c);
            progress(done.incrementAndGet(), total, row);
            return row;
          }));
    }
    pool.shutdown();
    var rows = new ArrayList<ResultRow>();
    for (int i = 0; i < futures.size(); i++) {
      try {
        rows.add(futures.get(i).get());
      } catch (InterruptedException e) {
        pool.shutdownNow();
        Thread.currentThread().interrupt();
        break;
      } catch (ExecutionException e) {
        rows.add(failed(companies.get(i), e.getCause()));
      }
    }
    return rows;
  }

  ResultRow one(CompanyRef c) {
    long start = System.nanoTime();
    try {
      if (search != null) {
        search.consumeSkipped();
      }
      SearchProvider provider = search;
      PageFetcher fetcher = fetchers.apply(c.ico());
      MatchResult r =
          new WebsiteMatcher(fetcher, provider, dns, cache, MatcherConfig.defaults(), sources)
              .match(c, allowSearch.test(c));
      boolean skipped = search != null && search.consumeSkipped();
      if (skipped) {
        // the matcher counted the refused call as a live search
        r =
            new MatchResult(
                r.ico(),
                r.name(),
                r.website(),
                r.status(),
                r.method(),
                r.evidenceUrl(),
                r.candidates(),
                r.httpFetches(),
                Math.max(0, r.searches() - 1),
                r.searchCacheHits(),
                r.fallbackTldsTried(),
                r.matcherVersion(),
                r.evidenceType(),
                r.sourceName());
      }
      return new ResultRow(r, millis(start), skipped, null);
    } catch (Throwable t) {
      LOG.warn("Matching {} failed", c.ico(), t);
      ResultRow f = failed(c, t);
      return new ResultRow(f.result(), millis(start), false, f.error());
    }
  }

  private static ResultRow failed(CompanyRef c, Throwable t) {
    var r =
        new MatchResult(
            c.ico(),
            c.name(),
            null,
            MatchStatus.NOT_FOUND,
            MatchMethod.NONE,
            null,
            List.of(),
            0,
            0,
            0,
            false);
    return new ResultRow(r, 0, false, t.getClass().getSimpleName() + ": " + t.getMessage());
  }

  private static long millis(long startNanos) {
    return (System.nanoTime() - startNanos) / 1_000_000;
  }

  private static synchronized void progress(int n, int total, ResultRow row) {
    MatchResult r = row.result();
    System.out.printf(
        "[%d/%d] %s %s %s %s fetches=%d searches=%d %.1fs%s%s%n",
        n,
        total,
        r.ico(),
        r.status(),
        r.method(),
        r.website() == null ? "-" : r.website(),
        r.httpFetches(),
        r.searches(),
        row.elapsedMs() / 1000.0,
        row.searchSkippedBudget() ? " search-skipped(budget)" : "",
        row.error() == null ? "" : " ERROR " + row.error());
  }
}
