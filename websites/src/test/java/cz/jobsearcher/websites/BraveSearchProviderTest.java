package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BraveSearchProviderTest {
  private static final String BODY =
      "{\"web\":{\"results\":[{\"url\":\"https://a.cz/\",\"title\":\"A\"},{\"url\":\"https://b.cz/x\",\"title\":\"B\"}]}}";

  private HttpServer server;
  private final List<String> uris = new CopyOnWriteArrayList<>();
  private final List<String> tokens = new CopyOnWriteArrayList<>();
  private final List<String> accepts = new CopyOnWriteArrayList<>();
  private final List<Long> times = new CopyOnWriteArrayList<>();
  private final AtomicInteger status429Left = new AtomicInteger();
  private volatile String retryAfter;
  private volatile int errorStatus;
  private volatile String errorBody = "";

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        ex -> {
          uris.add(ex.getRequestURI().toString());
          tokens.add(ex.getRequestHeaders().getFirst("X-Subscription-Token"));
          accepts.add(ex.getRequestHeaders().getFirst("Accept"));
          times.add(System.nanoTime());
          if (errorStatus != 0) {
            byte[] b = errorBody.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(errorStatus, b.length);
            ex.getResponseBody().write(b);
          } else if (status429Left.getAndDecrement() > 0) {
            if (retryAfter != null) {
              ex.getResponseHeaders().add("Retry-After", retryAfter);
            }
            ex.sendResponseHeaders(429, -1);
          } else {
            byte[] b = BODY.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
          }
          ex.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private String base() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @Test
  void parsesResultsAndSendsHeadersAndParams() {
    var p = new BraveSearchProvider("KEY", base(), Duration.ZERO, Duration.ofMillis(10), 3);
    List<SearchHit> hits = p.search("12345678 abc trade");
    assertThat(hits)
        .containsExactly(new SearchHit("https://a.cz/", "A"), new SearchHit("https://b.cz/x", "B"));
    assertThat(tokens).containsExactly("KEY");
    assertThat(accepts).containsExactly("application/json");
    assertThat(uris.get(0))
        .startsWith("/res/v1/web/search?q=12345678+abc+trade")
        .contains("country=ALL")
        .contains("search_lang=cs")
        .doesNotContain("country=cz")
        .contains("count=10");
  }

  @Test
  void throttlesToMinInterval() {
    var p = new BraveSearchProvider("K", base(), Duration.ofMillis(300), Duration.ofMillis(10), 3);
    p.search("a");
    p.search("b");
    p.search("c");
    assertThat(times).hasSize(3);
    assertThat(Duration.ofNanos(times.get(2) - times.get(0)))
        .isGreaterThanOrEqualTo(Duration.ofMillis(550));
  }

  @Test
  void retriesOn429WithBackoff() {
    status429Left.set(2);
    var p = new BraveSearchProvider("K", base(), Duration.ZERO, Duration.ofMillis(100), 3);
    assertThat(p.search("a")).hasSize(2);
    assertThat(uris).hasSize(3);
    // backoff 100ms then 200ms
    assertThat(Duration.ofNanos(times.get(2) - times.get(0)))
        .isGreaterThanOrEqualTo(Duration.ofMillis(280));
  }

  @Test
  void honoursRetryAfterAndGivesUp() {
    status429Left.set(100);
    retryAfter = "0";
    var p = new BraveSearchProvider("K", base(), Duration.ZERO, Duration.ofMillis(10), 2);
    assertThatThrownBy(() -> p.search("a"))
        .isInstanceOf(SearchException.class)
        .hasMessageContaining("429");
    assertThat(uris).hasSize(3);
  }

  @Test
  void emptyAndMalformedResponses() {
    assertThat(BraveSearchProvider.parse("{}")).isEmpty();
    assertThat(BraveSearchProvider.parse("{\"web\":{\"results\":[]}}")).isEmpty();
    assertThat(new ArrayList<>(BraveSearchProvider.parse(BODY))).hasSize(2);
  }

  @Test
  void clientErrorsAreNotRetriedAndExplainThemselves() {
    errorStatus = 422;
    errorBody = "{\"error\":{\"detail\":\"Unprocessable\"}}" + "x".repeat(800);
    var p = new BraveSearchProvider("SECRETKEY", base(), Duration.ZERO, Duration.ofMillis(10), 3);
    assertThatThrownBy(() -> p.search("a"))
        .isInstanceOf(SearchException.class)
        .hasMessageContaining("HTTP 422")
        .hasMessageContaining("Unprocessable")
        .hasMessageNotContaining("SECRETKEY")
        .satisfies(e -> assertThat(e.getMessage().length()).isLessThan(600));
    assertThat(uris).hasSize(1);
  }
}
