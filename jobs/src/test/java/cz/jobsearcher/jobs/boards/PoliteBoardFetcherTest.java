package cz.jobsearcher.jobs.boards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import cz.jobsearcher.boards.BoardFetchException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Against a local stub server; no real network. */
class PoliteBoardFetcherTest {
  HttpServer server;
  String base;
  volatile String robots;
  volatile String robotsType = "text/plain";
  final List<String> hits = new CopyOnWriteArrayList<>();
  final List<String> userAgents = new CopyOnWriteArrayList<>();

  @BeforeEach
  void start() throws IOException {
    robots = "User-agent: *\nAllow: /\n";
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", this::serve);
    server.start();
    base = "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  void serve(HttpExchange ex) throws IOException {
    String path = ex.getRequestURI().getPath();
    String query = ex.getRequestURI().getRawQuery();
    hits.add(path);
    String ua = ex.getRequestHeaders().getFirst("User-Agent");
    userAgents.add(ua);
    switch (path) {
      case "/robots.txt" -> send(ex, 200, robotsType, robots.getBytes(StandardCharsets.UTF_8));
      case "/forbidden" -> send(ex, 403, "text/html", "no".getBytes(StandardCharsets.UTF_8));
      case "/limited" -> send(ex, 429, "text/html", "slow".getBytes(StandardCharsets.UTF_8));
      case "/challenge" ->
          send(
              ex,
              200,
              "text/html",
              "<html><head><title>Just a moment...</title></head></html>"
                  .getBytes(StandardCharsets.UTF_8));
      case "/gone" -> send(ex, 410, "text/html", "gone".getBytes(StandardCharsets.UTF_8));
      case "/missing" -> send(ex, 404, "text/html", "missing".getBytes(StandardCharsets.UTF_8));
      case "/last" -> send(ex, 200, "text/html", "last page".getBytes(StandardCharsets.UTF_8));
      case "/list" -> {
        if ("page=6".equals(query)) {
          ex.getResponseHeaders().add("Location", "/last");
          send(ex, 302, "text/html", new byte[0]);
        } else {
          send(ex, 200, "text/html", "list".getBytes(StandardCharsets.UTF_8));
        }
      }
      case "/away" -> {
        ex.getResponseHeaders().add("Location", "http://localhost:1/elsewhere");
        send(ex, 302, "text/html", new byte[0]);
      }
      case "/loop" -> {
        ex.getResponseHeaders().add("Location", "/loop");
        send(ex, 302, "text/html", new byte[0]);
      }
      case "/latin2" ->
          send(
              ex,
              200,
              "text/html; charset=windows-1250",
              "Příliš žluťoučký kůň".getBytes(Charset.forName("windows-1250")));
      case "/nocharset" ->
          send(ex, 200, "text/html", "Příliš žluťoučký kůň".getBytes(StandardCharsets.UTF_8));
      default -> send(ex, 200, "text/html", "ok".getBytes(StandardCharsets.UTF_8));
    }
  }

  static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
    ex.getResponseHeaders().add("Content-Type", type);
    ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
    if (body.length > 0) {
      ex.getResponseBody().write(body);
    }
    ex.close();
  }

  PoliteBoardFetcher fetcher(int budget) {
    return new PoliteBoardFetcher("testboard", Duration.ofMillis(1), budget);
  }

  @Test
  void returnsStatusAndBody_sendsTheDefaultUserAgent_andCountsRequests() throws Exception {
    try (var f = fetcher(10)) {
      var page = f.get(base + "/ad/1");
      assertThat(page.status()).isEqualTo(200);
      assertThat(page.body()).isEqualTo("ok");
      assertThat(f.requests()).isEqualTo(1);
    }
    assertThat(userAgents).allMatch("job-searcher-crawler/0.1"::equals);
  }

  @Test
  void aHtmlRobotsPageThatContainsAllowEverythingDoesNotBlockTheBoard() throws Exception {
    robotsType = "text/html; charset=utf-8";
    robots =
        "<!DOCTYPE html>\n<html lang=\"cs\"><head><title>Test board</title>"
            + "<script>window.dataLayer = window.dataLayer || [];</script></head>\n<body>\n"
            + "  <div class=\"content\">\n"
            + "                User-agent: *\nAllow: /\n"
            + "Sitemap: https://jobs.example.test/sitemap.xml    </div>\n</body></html>\n";
    try (var f = fetcher(10)) {
      assertThat(f.get(base + "/nabidka/1").status()).isEqualTo(200);
      assertThat(f.get(base + "/other").body()).isEqualTo("ok");
    }
  }

  @Test
  void aHtmlRobotsPageWithoutAnyRuleAllowsEverything() throws Exception {
    robotsType = "text/html";
    robots = "<!DOCTYPE html><html><body><h1>Not a robots file</h1></body></html>";
    try (var f = fetcher(10)) {
      assertThat(f.get(base + "/nabidka/1").status()).isEqualTo(200);
    }
  }

  @Test
  void robotsDisallowIsABoardFetchException_andNoRequestIsMade() throws Exception {
    robots = "User-agent: *\nDisallow: /private\n";
    try (var f = fetcher(10)) {
      assertThatThrownBy(() -> f.get(base + "/private/x")).isInstanceOf(BoardFetchException.class);
      assertThat(hits).doesNotContain("/private/x");
      assertThat(f.get(base + "/public").status()).isEqualTo(200);
    }
  }

  @Test
  void a403And429AndAChallengePageAreBoardFetchExceptions_andStickToTheRun() throws Exception {
    try (var f = fetcher(10)) {
      assertThatThrownBy(() -> f.get(base + "/forbidden")).isInstanceOf(BoardFetchException.class);
      int before = hits.size();
      assertThatThrownBy(() -> f.get(base + "/fine")).isInstanceOf(BoardFetchException.class);
      assertThat(hits).hasSize(before);
    }
    try (var f = fetcher(10)) {
      assertThatThrownBy(() -> f.get(base + "/limited")).isInstanceOf(BoardFetchException.class);
    }
    try (var f = fetcher(10)) {
      assertThatThrownBy(() -> f.get(base + "/challenge"))
          .isInstanceOf(BoardFetchException.class)
          .hasMessageContaining("challenge");
      assertThatThrownBy(() -> f.get(base + "/fine")).isInstanceOf(BoardFetchException.class);
    }
  }

  @Test
  void a404And410AreReturnedAsPages() throws Exception {
    try (var f = fetcher(10)) {
      assertThat(f.get(base + "/missing").status()).isEqualTo(404);
      assertThat(f.get(base + "/gone").status()).isEqualTo(410);
    }
  }

  @Test
  void theBudgetEndsTheRun() throws Exception {
    try (var f = fetcher(2)) {
      f.get(base + "/a");
      f.get(base + "/b");
      assertThat(f.requests()).isEqualTo(2);
      assertThatThrownBy(() -> f.get(base + "/c"))
          .isInstanceOf(BoardFetchException.class)
          .hasMessageContaining("request cap");
      assertThat(hits).doesNotContain("/c");
    }
  }

  @Test
  void redirectsOnTheSameHostAreFollowed_eachHopCountsAgainstTheBudget() throws Exception {
    try (var f = fetcher(10)) {
      var page = f.get(base + "/list?page=6");
      assertThat(page.status()).isEqualTo(200);
      assertThat(page.body()).isEqualTo("last page");
      assertThat(f.requests()).isEqualTo(2);
    }
    try (var f = fetcher(1)) {
      assertThatThrownBy(() -> f.get(base + "/list?page=6"))
          .isInstanceOf(BoardFetchException.class);
    }
  }

  @Test
  void aRedirectToAnotherHostOrWithoutEndIsRefused() throws Exception {
    try (var f = fetcher(10)) {
      assertThatThrownBy(() -> f.get(base + "/away"))
          .isInstanceOf(BoardFetchException.class)
          .hasMessageContaining("another host");
    }
    try (var f = fetcher(20)) {
      assertThatThrownBy(() -> f.get(base + "/loop")).isInstanceOf(IOException.class);
    }
  }

  @Test
  void theBodyIsDecodedWithTheResponseCharset_elseUtf8() throws Exception {
    try (var f = fetcher(10)) {
      assertThat(f.get(base + "/latin2").body()).isEqualTo("Příliš žluťoučký kůň");
      assertThat(f.get(base + "/nocharset").body()).isEqualTo("Příliš žluťoučký kůň");
    }
  }
}
