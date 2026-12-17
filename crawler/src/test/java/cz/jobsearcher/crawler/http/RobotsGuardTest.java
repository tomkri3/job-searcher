package cz.jobsearcher.crawler.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** {@link RobotsGuard} rule matching, caching and failure handling. */
class RobotsGuardTest {

  static final String UA = "crawler-x/0.1 (test)";

  final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T10:00:00Z"));
  final RobotsGuard guard = new RobotsGuard(UA, Duration.ofHours(24), clock);

  static final String SITE_RULES =
      """
      User-agent: *
      Disallow: /rpc/
      Disallow: /search
      Disallow: /*?*sort=
      Allow: /rpc/public
      """;

  /** Serves {@code body} as a 200 text/plain robots.txt. */
  static RobotsGuard.Fetcher serving(String body, AtomicInteger calls) {
    return uri -> {
      calls.incrementAndGet();
      return new RobotsGuard.RobotsResponse(
          200, body.getBytes(StandardCharsets.UTF_8), "text/plain");
    };
  }

  boolean allowed(String rules, String url) {
    return guard.isAllowed(URI.create(url), serving(rules, new AtomicInteger()));
  }

  @Test
  void disallowAndAllowRulesApply() {
    assertThat(allowed(SITE_RULES, "https://a.example/jobs/1")).isTrue();
    assertThat(allowed(SITE_RULES, "https://b.example/rpc/listing")).isFalse();
    assertThat(allowed(SITE_RULES, "https://c.example/search?q=x")).isFalse();
    assertThat(allowed(SITE_RULES, "https://d.example/list?page=2")).isTrue();
    assertThat(allowed(SITE_RULES, "https://e.example/list?page=2&sort=price")).isFalse();
  }

  @Test
  void theAgentSpecificGroupWinsOverTheWildcard() {
    String rules = "User-agent: crawler-x\nDisallow: /\n\nUser-agent: *\nDisallow:\n";
    assertThat(allowed(rules, "https://f.example/anything")).isFalse();
  }

  @Test
  void disallowEverything() {
    String rules = "User-agent: *\nDisallow: /\n";
    assertThat(allowed(rules, "https://g.example/")).isFalse();
    assertThat(allowed(rules, "https://g.example/a/b")).isFalse();
  }

  @Test
  void rulesAreCachedForTheTtlThenRefetched() {
    AtomicInteger calls = new AtomicInteger();
    RobotsGuard.Fetcher f = serving(SITE_RULES, calls);
    URI page = URI.create("https://www.example.com/jobs/1/");
    guard.isAllowed(page, f);
    guard.isAllowed(URI.create("https://www.example.com/rpc/x"), f);
    assertThat(calls).hasValue(1);

    clock.advance(Duration.ofHours(23));
    guard.isAllowed(page, f);
    assertThat(calls).hasValue(1);

    clock.advance(Duration.ofHours(2));
    guard.isAllowed(page, f);
    assertThat(calls).hasValue(2);
  }

  @Test
  void cacheIsPerSchemeHostAndPort() {
    AtomicInteger calls = new AtomicInteger();
    RobotsGuard.Fetcher f = serving(SITE_RULES, calls);
    guard.isAllowed(URI.create("https://www.example.com/a"), f);
    guard.isAllowed(URI.create("http://www.example.com/a"), f);
    guard.isAllowed(URI.create("https://www.example.com:8443/a"), f);
    guard.isAllowed(URI.create("https://WWW.example.com:443/b"), f);
    assertThat(calls).hasValue(3);
  }

  @Test
  void clientErrorAllowsAllServerErrorDisallowsAllForAShortTime() {
    URI uri = URI.create("https://a.example/x");
    assertThat(guard.isAllowed(uri, u -> new RobotsGuard.RobotsResponse(404, null, null))).isTrue();

    AtomicInteger calls = new AtomicInteger();
    URI other = URI.create("https://b.example/x");
    RobotsGuard.Fetcher failing =
        u -> {
          calls.incrementAndGet();
          return new RobotsGuard.RobotsResponse(503, null, null);
        };
    assertThat(guard.isAllowed(other, failing)).isFalse();
    assertThat(guard.isAllowed(other, failing)).isFalse();
    assertThat(calls).hasValue(1);
    clock.advance(RobotsGuard.FAILURE_TTL.plusSeconds(1));
    guard.isAllowed(other, failing);
    assertThat(calls).hasValue(2);
  }

  @Test
  void ioErrorDisallowsAll() {
    assertThat(
            guard.isAllowed(
                URI.create("https://c.example/x"),
                u -> {
                  throw new IOException("connection reset");
                }))
        .isFalse();
  }

  @Test
  void blockedRobotsFetchPropagatesAndIsNotCached() {
    URI uri = URI.create("https://d.example/x");
    assertThatThrownBy(() ->
            guard.isAllowed(
                uri,
                u -> {
                  throw new SourceBlockedException("d.example", 429, u);
                }))
        .isInstanceOf(SourceBlockedException.class);
    assertThat(guard.isAllowed(uri, u -> new RobotsGuard.RobotsResponse(404, null, null))).isTrue();
  }

  @Test
  void crawlDelayIsExposedInMilliseconds() {
    URI uri = URI.create("https://e.example/x");
    guard.isAllowed(
        uri,
        u ->
            new RobotsGuard.RobotsResponse(
                200, "User-agent: *\nCrawl-delay: 5\nDisallow: /no\n".getBytes(), "text/plain"));
    assertThat(guard.crawlDelay(uri)).contains(Duration.ofSeconds(5));
    assertThat(guard.crawlDelay(URI.create("https://unknown.example/"))).isEmpty();
  }

  @Test
  void robotsUriAndOrigin() {
    assertThat(RobotsGuard.robotsUri(URI.create("http://localhost:8089/a/b?c=d")))
        .isEqualTo(URI.create("http://localhost:8089/robots.txt"));
    assertThat(RobotsGuard.originOf(URI.create("https://Shop.example.com/s/")))
        .isEqualTo("https://shop.example.com:443");
  }

  /** A clock the test can move forward. */
  static final class MutableClock extends Clock {
    private Instant now;

    MutableClock(Instant start) {
      this.now = start;
    }

    void advance(Duration d) {
      now = now.plus(d);
    }

    @Override
    public java.time.ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
