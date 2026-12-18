package cz.jobsearcher.crawler.http;

import java.time.Duration;
import java.util.List;

/**
 * Immutable settings of a {@link DefaultPoliteHttpClient}. Start from {@link #defaults()} and
 * change fields with the {@code with...} methods.
 *
 * @param userAgent the User-Agent header; the token before the first {@code /} is also the agent
 *     name matched in robots.txt. Put a contact URL or address in it when running for real.
 * @param minDelay minimum gap between two requests to the same host (a larger robots.txt
 *     Crawl-delay wins)
 * @param jitter upper bound of a uniform random extra gap added to {@code minDelay}
 * @param maxAttempts tries per request (1 = no retry) for IO errors, timeouts and 5xx
 * @param retryBackoff wait before try 2, 3, ...; the last entry repeats; empty = no wait
 * @param connectTimeout TCP connect timeout
 * @param readTimeout socket and response timeout
 * @param maxRedirects most redirect hops followed per request
 * @param robotsCacheTtl how long a fetched robots.txt is cached
 */
public record CrawlerSettings(
    String userAgent,
    Duration minDelay,
    Duration jitter,
    int maxAttempts,
    List<Duration> retryBackoff,
    Duration connectTimeout,
    Duration readTimeout,
    int maxRedirects,
    Duration robotsCacheTtl) {

  /** Default User-Agent: generic, with no contact details. */
  public static final String DEFAULT_USER_AGENT = "job-searcher-crawler/0.1";

  public CrawlerSettings {
    retryBackoff = retryBackoff == null ? List.of() : List.copyOf(retryBackoff);
  }

  /** 2 s +/- 1 s between requests per host, 3 attempts, 10 s connect, 30 s read, 5 redirects. */
  public static CrawlerSettings defaults() {
    return new CrawlerSettings(
        DEFAULT_USER_AGENT,
        Duration.ofSeconds(2),
        Duration.ofSeconds(1),
        3,
        List.of(Duration.ofSeconds(2), Duration.ofSeconds(5)),
        Duration.ofSeconds(10),
        Duration.ofSeconds(30),
        5,
        Duration.ofHours(1));
  }

  public CrawlerSettings withUserAgent(String v) {
    return new CrawlerSettings(
        v,
        minDelay,
        jitter,
        maxAttempts,
        retryBackoff,
        connectTimeout,
        readTimeout,
        maxRedirects,
        robotsCacheTtl);
  }

  public CrawlerSettings withPacing(Duration minDelay, Duration jitter) {
    return new CrawlerSettings(
        userAgent,
        minDelay,
        jitter,
        maxAttempts,
        retryBackoff,
        connectTimeout,
        readTimeout,
        maxRedirects,
        robotsCacheTtl);
  }

  public CrawlerSettings withRetries(int maxAttempts, List<Duration> retryBackoff) {
    return new CrawlerSettings(
        userAgent,
        minDelay,
        jitter,
        maxAttempts,
        retryBackoff,
        connectTimeout,
        readTimeout,
        maxRedirects,
        robotsCacheTtl);
  }

  public CrawlerSettings withTimeouts(Duration connectTimeout, Duration readTimeout) {
    return new CrawlerSettings(
        userAgent,
        minDelay,
        jitter,
        maxAttempts,
        retryBackoff,
        connectTimeout,
        readTimeout,
        maxRedirects,
        robotsCacheTtl);
  }

  public CrawlerSettings withMaxRedirects(int v) {
    return new CrawlerSettings(
        userAgent,
        minDelay,
        jitter,
        maxAttempts,
        retryBackoff,
        connectTimeout,
        readTimeout,
        v,
        robotsCacheTtl);
  }

  public CrawlerSettings withRobotsCacheTtl(Duration v) {
    return new CrawlerSettings(
        userAgent,
        minDelay,
        jitter,
        maxAttempts,
        retryBackoff,
        connectTimeout,
        readTimeout,
        maxRedirects,
        v);
  }
}
