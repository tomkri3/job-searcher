package cz.jobsearcher.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import cz.jobsearcher.jobs.MpsvDownloader.DownloadException;
import cz.jobsearcher.jobs.MpsvDownloader.Validators;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The conditional GET, against a local stub server; no real network. */
class MpsvDownloaderTest {
  static final String BODY = "{\"polozky\":[]}";
  static final String ETAG = "\"abc123\"";
  static final String MODIFIED = "Thu, 17 Dec 2026 22:09:32 GMT";

  @TempDir Path dir;
  HttpServer server;
  String url;
  final AtomicInteger hits = new AtomicInteger();
  final List<HttpExchangeInfo> seen = new CopyOnWriteArrayList<>();
  volatile Consumer<HttpExchange> handler;

  record HttpExchangeInfo(String userAgent, String ifNoneMatch, String ifModifiedSince) {}

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/volna-mista.json",
        ex -> {
          hits.incrementAndGet();
          var h = ex.getRequestHeaders();
          seen.add(
              new HttpExchangeInfo(
                  h.getFirst("User-Agent"),
                  h.getFirst("If-None-Match"),
                  h.getFirst("If-Modified-Since")));
          handler.accept(ex);
          ex.close();
        });
    server.start();
    url = "http://127.0.0.1:" + server.getAddress().getPort() + "/volna-mista.json";
    handler = ex -> serve(ex, 200, BODY);
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  static void serve(HttpExchange ex, int status, String body) {
    try {
      ex.getResponseHeaders().add("ETag", ETAG);
      ex.getResponseHeaders().add("Last-Modified", MODIFIED);
      byte[] b = body.getBytes(StandardCharsets.UTF_8);
      if (status == 304) {
        ex.sendResponseHeaders(304, -1);
      } else {
        ex.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
        ex.getResponseBody().write(b);
      }
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }

  MpsvDownloader downloader(long maxBytes) {
    return new MpsvDownloader(
        url, Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofMillis(20), maxBytes);
  }

  @Test
  void firstRunDownloads_thenTheStoredValidatorsGetA304() throws Exception {
    Path file = dir.resolve("a.json");
    var first = downloader(1000).download(Validators.NONE, file);
    assertThat(first.notModified()).isFalse();
    assertThat(first.requests()).isEqualTo(1);
    assertThat(first.etag()).isEqualTo(ETAG);
    assertThat(first.lastModified()).isEqualTo(Instant.parse("2026-12-17T22:09:32Z"));
    assertThat(Files.readString(file)).isEqualTo(BODY);
    assertThat(seen.get(0).userAgent()).isEqualTo("job-searcher/1 (personal, non-commercial)");
    assertThat(seen.get(0).ifNoneMatch()).isNull();
    assertThat(seen.get(0).ifModifiedSince()).isNull();

    handler =
        ex -> {
          boolean match = ETAG.equals(ex.getRequestHeaders().getFirst("If-None-Match"));
          serve(ex, match ? 304 : 200, BODY);
        };
    Path second = dir.resolve("b.json");
    var again =
        downloader(1000).download(new Validators(first.etag(), first.lastModified()), second);
    assertThat(again.notModified()).isTrue();
    assertThat(again.requests()).isEqualTo(1);
    assertThat(again.etag()).isEqualTo(ETAG);
    assertThat(again.file()).isNull();
    assertThat(second).doesNotExist();
    assertThat(seen.get(1).ifNoneMatch()).isEqualTo(ETAG);
    assertThat(seen.get(1).ifModifiedSince()).isEqualTo("Thu, 17 Dec 2026 22:09:32 GMT");
    assertThat(hits).hasValue(2);
  }

  @Test
  void aServerErrorIsRetriedOnce() throws Exception {
    var calls = new AtomicInteger();
    handler = ex -> serve(ex, calls.incrementAndGet() == 1 ? 503 : 200, BODY);
    var r = downloader(1000).download(Validators.NONE, dir.resolve("a.json"));
    assertThat(r.requests()).isEqualTo(2);
    assertThat(Files.readString(r.file())).isEqualTo(BODY);
  }

  @Test
  void twoServerErrorsFailTheRunWithAtMostTwoRequests() {
    handler = ex -> serve(ex, 500, "");
    Path file = dir.resolve("a.json");
    assertThatThrownBy(() -> downloader(1000).download(Validators.NONE, file))
        .isInstanceOfSatisfying(
            DownloadException.class,
            e -> {
              assertThat(e.requests()).isEqualTo(2);
              assertThat(e.getMessage()).contains("HTTP 500");
            });
    assertThat(hits).hasValue(2);
    assertThat(file).doesNotExist();
  }

  @Test
  void aConnectionErrorIsRetriedOnceThenFails() {
    server.stop(0);
    var bad =
        new MpsvDownloader(
            url, Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofMillis(10), 1000);
    assertThatThrownBy(() -> bad.download(Validators.NONE, dir.resolve("a.json")))
        .isInstanceOfSatisfying(
            DownloadException.class, e -> assertThat(e.requests()).isEqualTo(2));
  }

  @Test
  void aClientErrorOrRedirectIsNotRetried() {
    handler = ex -> serve(ex, 404, "no");
    assertThatThrownBy(() -> downloader(1000).download(Validators.NONE, dir.resolve("a.json")))
        .isInstanceOfSatisfying(
            DownloadException.class,
            e -> {
              assertThat(e.requests()).isEqualTo(1);
              assertThat(e.getMessage()).contains("HTTP 404");
            });
    handler =
        ex -> {
          try {
            ex.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
            ex.sendResponseHeaders(302, -1);
          } catch (IOException e) {
            throw new RuntimeException(e);
          }
        };
    assertThatThrownBy(() -> downloader(1000).download(Validators.NONE, dir.resolve("b.json")))
        .isInstanceOfSatisfying(
            DownloadException.class, e -> assertThat(e.requests()).isEqualTo(1));
    assertThat(hits).hasValue(2);
  }

  @Test
  void aDeclaredSizeOverTheCapIsRefusedBeforeReadingTheBody() {
    handler = ex -> serve(ex, 200, "x".repeat(500));
    Path file = dir.resolve("a.json");
    assertThatThrownBy(() -> downloader(100).download(Validators.NONE, file))
        .isInstanceOfSatisfying(
            DownloadException.class,
            e -> {
              assertThat(e.getMessage()).contains("over the cap");
              assertThat(e.requests()).isEqualTo(1);
            });
    assertThat(file).doesNotExist();
  }

  @Test
  void aChunkedBodyOverTheCapIsCutOffAndDeleted() {
    handler =
        ex -> {
          try {
            ex.sendResponseHeaders(200, 0); // chunked: no Content-Length
            var out = ex.getResponseBody();
            for (int i = 0; i < 50; i++) {
              out.write("x".repeat(100).getBytes(StandardCharsets.UTF_8));
            }
          } catch (IOException ignored) {
            // the client hangs up once it has seen enough
          }
        };
    Path file = dir.resolve("a.json");
    assertThatThrownBy(() -> downloader(1000).download(Validators.NONE, file))
        .isInstanceOfSatisfying(
            DownloadException.class,
            e -> {
              assertThat(e.getMessage()).contains("over the cap");
              assertThat(e.requests()).isEqualTo(1);
            });
    assertThat(file).doesNotExist();
    assertThat(hits).hasValue(1);
  }

  @Test
  void neverMoreThanTwoRequestsWhateverHappens() {
    var codes = new ArrayList<>(List.of(502, 504, 200));
    handler = ex -> serve(ex, codes.remove(0), BODY);
    assertThatThrownBy(() -> downloader(1000).download(Validators.NONE, dir.resolve("a.json")))
        .isInstanceOf(DownloadException.class);
    assertThat(hits).hasValue(2);
  }
}
