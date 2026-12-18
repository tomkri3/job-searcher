package cz.jobsearcher.companies;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sequential, throttled ARES detail client with an on-disk cache (one file per IČO, raw JSON). Not
 * thread-safe by design: ARES asks clients not to parallelise. 404 results are cached too.
 */
public final class AresClient {

  public static final String DEFAULT_BASE_URL =
      "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest/ekonomicke-subjekty/";

  private static final Logger LOG = LoggerFactory.getLogger(AresClient.class);
  private static final ObjectMapper MAPPER = JsonMapper.builder().build();

  private final String baseUrl;
  private final Path cacheDir;
  private final Duration minInterval;
  private final int maxAttempts;
  private final Duration backoff;
  private final HttpClient client = HttpClient.newHttpClient();
  private long lastRequestNanos;
  private boolean requestedBefore;
  private int requests;

  /**
   * @param baseUrl detail endpoint prefix ending with a slash (injectable for tests)
   * @param minInterval minimum pause between two requests (use at least 150 ms against ARES)
   * @param backoff initial retry delay, doubled per attempt
   */
  public AresClient(
      String baseUrl, Path cacheDir, Duration minInterval, int maxAttempts, Duration backoff) {
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    this.cacheDir = cacheDir;
    this.minInterval = minInterval;
    this.maxAttempts = maxAttempts;
    this.backoff = backoff;
  }

  public static AresClient withDefaults(Path cacheDir) {
    return new AresClient(
        DEFAULT_BASE_URL, cacheDir, Duration.ofMillis(200), 5, Duration.ofSeconds(2));
  }

  /** Detail for an IČO; empty if ARES does not know it (HTTP 404). */
  public Optional<AresSubject> fetch(String ico) throws IOException, InterruptedException {
    Path json = cacheDir.resolve(ico + ".json");
    Path missing = cacheDir.resolve(ico + ".404");
    if (Files.exists(json)) {
      return Optional.of(parse(Files.readString(json, StandardCharsets.UTF_8)));
    }
    if (Files.exists(missing)) {
      return Optional.empty();
    }
    Optional<String> body = fetchRaw(ico);
    Files.createDirectories(cacheDir);
    if (body.isEmpty()) {
      Files.writeString(missing, "");
      return Optional.empty();
    }
    AresSubject parsed = parse(body.get());
    Files.writeString(json, body.get(), StandardCharsets.UTF_8);
    return Optional.of(parsed);
  }

  /**
   * The raw detail JSON of an IČO straight from ARES, without the on-disk cache (the caller caches,
   * e.g. in a database); empty on HTTP 404. Throttled and retried like {@link #fetch}; throws
   * {@link IOException} when the retries are used up.
   */
  public Optional<String> fetchRaw(String ico) throws IOException, InterruptedException {
    var request =
        HttpRequest.newBuilder(URI.create(baseUrl + ico))
            .header("User-Agent", ResDownloader.USER_AGENT)
            .header("Accept", "application/json")
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build();
    Duration delay = backoff;
    for (int attempt = 1; ; attempt++) {
      throttle();
      requests++;
      int status;
      String body = "";
      try {
        HttpResponse<String> resp =
            client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        status = resp.statusCode();
        body = resp.body();
      } catch (IOException e) {
        status = -1;
        LOG.warn("ARES I/O error for {} (attempt {}): {}", ico, attempt, e.toString());
      }
      if (status == 200) {
        parse(body); // a body that does not parse is an error, not a cache entry
        return Optional.of(body);
      }
      if (status == 404) {
        return Optional.empty();
      }
      boolean retryable = status == -1 || status == 429 || status >= 500;
      if (!retryable || attempt >= maxAttempts) {
        throw new IOException("ARES request for " + ico + " failed: HTTP " + status);
      }
      LOG.warn("ARES HTTP {} for {}, retrying in {}", status, ico, delay);
      Thread.sleep(delay);
      delay = delay.multipliedBy(2);
    }
  }

  /** HTTP requests sent so far by this client (retries included). */
  public int requestCount() {
    return requests;
  }

  private void throttle() throws InterruptedException {
    if (requestedBefore) {
      long waitMs = minInterval.toMillis() - (System.nanoTime() - lastRequestNanos) / 1_000_000;
      if (waitMs > 0) {
        Thread.sleep(waitMs);
      }
    }
    requestedBefore = true;
    lastRequestNanos = System.nanoTime();
  }

  /** Parses the detail JSON of ARES. */
  public static AresSubject parse(String json) {
    JsonNode root = MAPPER.readTree(json);
    JsonNode seat = root.path("sidlo");
    return new AresSubject(
        text(root, "ico"),
        text(root, "obchodniJmeno"),
        text(seat, "textovaAdresa"),
        text(seat, "kodKraje"),
        text(seat, "kodOkresu"),
        text(seat, "kodObce"),
        text(seat, "kodAdresnihoMista"),
        text(root, "pravniForma"),
        "AKTIVNI".equals(root.path("seznamRegistraci").path("stavZdrojeRes").asString("")),
        text(seat, "nazevObce"),
        text(seat, "psc"));
  }

  private static String text(JsonNode node, String field) {
    JsonNode v = node.path(field);
    return v.isMissingNode() || v.isNull() ? null : v.asString();
  }
}
