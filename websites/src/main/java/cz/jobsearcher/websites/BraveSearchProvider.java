package cz.jobsearcher.websites;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Brave Search API client. Throttled (default at most one request per second, the free-plan limit);
 * on HTTP 429 it backs off (Retry-After if given, else exponential) and retries.
 */
public final class BraveSearchProvider implements SearchProvider {
  private static final Logger LOG = LoggerFactory.getLogger(BraveSearchProvider.class);
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private final String apiKey;
  private final String baseUrl;
  private final long minIntervalNanos;
  private final long backoffBaseMillis;
  private final int maxRetries;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private long lastRequestNanos;
  private boolean everRequested;

  /** Free-plan defaults: 1 request/second, 429 backoff 2s, 4s, 8s (max 3 retries). */
  public BraveSearchProvider(String apiKey, String baseUrl) {
    this(apiKey, baseUrl, Duration.ofSeconds(1), Duration.ofSeconds(2), 3);
  }

  public BraveSearchProvider(
      String apiKey, String baseUrl, Duration minInterval, Duration backoffBase, int maxRetries) {
    this.apiKey = apiKey;
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.minIntervalNanos = minInterval.toNanos();
    this.backoffBaseMillis = backoffBase.toMillis();
    this.maxRetries = maxRetries;
  }

  @Override
  public String name() {
    return "brave";
  }

  @Override
  public List<SearchHit> search(String query) throws SearchException {
    URI uri =
        URI.create(
            baseUrl
                + "/res/v1/web/search?q="
                + URLEncoder.encode(query, StandardCharsets.UTF_8)
                + "&country=ALL&search_lang=cs&count=10");
    HttpRequest req =
        HttpRequest.newBuilder(uri)
            .header("Accept", "application/json")
            .header("X-Subscription-Token", apiKey)
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build();
    for (int attempt = 0; ; attempt++) {
      throttle();
      HttpResponse<String> resp;
      try {
        resp = http.send(req, HttpResponse.BodyHandlers.ofString());
      } catch (IOException e) {
        throw new SearchException("Brave request failed: " + e.getMessage(), e);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new SearchException("Interrupted", e);
      }
      if (resp.statusCode() == 429) {
        if (attempt >= maxRetries) {
          throw new SearchException(
              "Brave rate limit (429) persisted after " + attempt + " retries");
        }
        long wait = retryAfterMillis(resp).orElse(backoffBaseMillis << attempt);
        LOG.warn("Brave 429, backing off {} ms", wait);
        sleep(wait);
        continue;
      }
      if (resp.statusCode() != 200) {
        throw new SearchException(
            "Brave returned HTTP " + resp.statusCode() + ": " + truncate(resp.body()));
      }
      RawResponseCapture.set(resp.body());
      return parse(resp.body());
    }
  }

  private static String truncate(String body) {
    if (body == null) {
      return "";
    }
    String b = body.strip();
    return b.length() <= 500 ? b : b.substring(0, 500) + "...";
  }

  static List<SearchHit> parse(String json) {
    List<SearchHit> out = new ArrayList<>();
    JsonNode results = MAPPER.readTree(json).path("web").path("results");
    if (results.isArray()) {
      for (JsonNode n : results) {
        String url = n.path("url").asString("");
        if (!url.isBlank()) {
          out.add(new SearchHit(url, n.path("title").asString("")));
        }
      }
    }
    return out;
  }

  private static java.util.OptionalLong retryAfterMillis(HttpResponse<?> resp) {
    return resp.headers()
        .firstValue("Retry-After")
        .map(v -> {
          try {
            return java.util.OptionalLong.of(Long.parseLong(v.trim()) * 1000);
          } catch (NumberFormatException e) {
            return java.util.OptionalLong.empty();
          }
        })
        .orElse(java.util.OptionalLong.empty());
  }

  private synchronized void throttle() {
    if (everRequested) {
      long wait = minIntervalNanos - (System.nanoTime() - lastRequestNanos);
      if (wait > 0) {
        sleep(wait / 1_000_000 + 1);
      }
    }
    everRequested = true;
    lastRequestNanos = System.nanoTime();
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new SearchException("Interrupted", e);
    }
  }
}
