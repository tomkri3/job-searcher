package cz.jobsearcher.jobs.boards;

import cz.jobsearcher.boards.BoardFetchException;
import cz.jobsearcher.boards.BoardFetcher;
import cz.jobsearcher.crawler.http.CrawlerSettings;
import cz.jobsearcher.crawler.http.DefaultPoliteHttpClient;
import cz.jobsearcher.crawler.http.FetchFailedException;
import cz.jobsearcher.crawler.http.FetchOptions;
import cz.jobsearcher.crawler.http.HostNotAllowedException;
import cz.jobsearcher.crawler.http.HostPolicy;
import cz.jobsearcher.crawler.http.HttpResponse;
import cz.jobsearcher.crawler.http.HttpSession;
import cz.jobsearcher.crawler.http.RequestBudgetExceededException;
import cz.jobsearcher.crawler.http.RobotsDisallowedException;
import cz.jobsearcher.crawler.http.SourceBlockedException;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * The {@link BoardFetcher} of one board and one run, on the polite HTTP client: robots.txt is
 * obeyed, requests to the host are at least {@code minInterval} apart, the run has a request
 * budget, and the default User-Agent is sent.
 *
 * <p>A 403 or 429, a challenge page, a robots refusal or a used-up budget throws {@link
 * BoardFetchException}, and every later call throws it at once without a request (a board that
 * refuses us is left alone for the rest of the run). 404 and 410 are returned as a normal {@link
 * Page}. A request that fails for good (network error, 5xx after the retries, any other 4xx) throws
 * {@link IOException}: the reader skips that page.
 */
public final class PoliteBoardFetcher implements BoardFetcher, AutoCloseable {

  /** Lower-case fragments that only a bot-challenge or block page contains. */
  private static final List<String> CHALLENGE_MARKERS =
      List.of(
          "<title>just a moment",
          "cf-browser-verification",
          "/cdn-cgi/challenge-platform",
          "attention required! | cloudflare",
          "checking your browser before accessing",
          "_incapsula_resource",
          "enable javascript and cookies to continue",
          "ddos protection by ddos-guard");

  private static final int CHALLENGE_SCAN_CHARS = 30_000;
  private static final int MAX_REDIRECTS = 5;

  private final DefaultPoliteHttpClient client;
  private final boolean ownsClient;
  private final HttpSession session;
  private volatile String refusal;

  /** A fetcher with its own client: default User-Agent, {@code minInterval} between requests. */
  public PoliteBoardFetcher(String sourceCode, Duration minInterval, int maxRequests) {
    this(
        DefaultPoliteHttpClient.create(
            CrawlerSettings.defaults().withPacing(minInterval, Duration.ZERO), HostPolicy.open()),
        true,
        sourceCode,
        maxRequests);
  }

  /** A fetcher on a given client (tests); the client stays open when this is closed. */
  PoliteBoardFetcher(DefaultPoliteHttpClient client, String sourceCode, int maxRequests) {
    this(client, false, sourceCode, maxRequests);
  }

  private PoliteBoardFetcher(
      DefaultPoliteHttpClient client, boolean ownsClient, String sourceCode, int maxRequests) {
    this.client = client;
    this.ownsClient = ownsClient;
    this.session = client.openSession("board-" + sourceCode, maxRequests);
  }

  /** Requests sent in this run (retries and redirect hops included, robots.txt excluded). */
  public int requests() {
    return session.requestsMade();
  }

  @Override
  public Page get(String url) throws IOException, BoardFetchException {
    if (refusal != null) {
      throw new BoardFetchException(refusal);
    }
    URI uri;
    try {
      uri = URI.create(url);
    } catch (IllegalArgumentException e) {
      throw new IOException("not a URL: " + url, e);
    }
    HttpResponse r;
    try {
      r = session.get(uri, FetchOptions.NO_REDIRECTS);
      // redirects are followed here, on the same host only; each hop is a paced, counted request
      for (int hop = 0;
          r.status() >= 300 && r.status() < 400 && r.header("Location").isPresent();
          hop++) {
        if (hop >= MAX_REDIRECTS) {
          throw new IOException("more than " + MAX_REDIRECTS + " redirects from " + url);
        }
        URI next = uri.resolve(r.header("Location").get().strip());
        if (next.getHost() == null || !next.getHost().equalsIgnoreCase(uri.getHost())) {
          throw new BoardFetchException("redirect to another host refused: " + uri + " -> " + next);
        }
        uri = next;
        r = session.get(uri, FetchOptions.NO_REDIRECTS);
      }
    } catch (SourceBlockedException e) {
      throw refuse("the board blocks us: " + e.getMessage(), e);
    } catch (RobotsDisallowedException e) {
      // robots.txt of the host disallows this URL only; other URLs may be fine, so not sticky
      throw new BoardFetchException(e.getMessage(), e);
    } catch (RequestBudgetExceededException e) {
      throw refuse(e.getMessage(), e);
    } catch (HostNotAllowedException e) {
      throw new BoardFetchException(e.getMessage(), e);
    } catch (FetchFailedException e) {
      throw new IOException(e.getMessage(), e);
    }
    int status = r.status();
    if (status == 403 || status == 429) {
      throw refuse("the board answered HTTP " + status + " for " + uri, null);
    }
    String body = r.text();
    if (isChallenge(body)) {
      throw refuse("the board answered a challenge page for " + uri, null);
    }
    return new Page(status, body);
  }

  private BoardFetchException refuse(String message, Throwable cause) {
    refusal = message;
    return cause == null
        ? new BoardFetchException(message)
        : new BoardFetchException(message, cause);
  }

  static boolean isChallenge(String body) {
    if (body == null || body.isEmpty()) {
      return false;
    }
    String head =
        body.substring(0, Math.min(body.length(), CHALLENGE_SCAN_CHARS)).toLowerCase(Locale.ROOT);
    for (String m : CHALLENGE_MARKERS) {
      if (head.contains(m)) {
        return true;
      }
    }
    return false;
  }

  @Override
  public void close() {
    if (ownsClient) {
      client.close();
    }
  }
}
