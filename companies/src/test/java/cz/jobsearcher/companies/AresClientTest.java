package cz.jobsearcher.companies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AresClientTest {

  private static final String BODY =
      """
      {"ico":"00000301","obchodniJmeno":"Test s.r.o.","sidlo":{"kodKraje":19,"kodOkresu":3100,
      "kodObce":554782,"textovaAdresa":"Dlouhá 5, 110 00 Praha","kodAdresnihoMista":123456},
      "pravniForma":"112","seznamRegistraci":{"stavZdrojeRes":"AKTIVNI"}}
      """;

  private HttpServer server;
  private final AtomicInteger requests = new AtomicInteger();
  private final AtomicInteger failuresLeft = new AtomicInteger();
  private String base;

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/ares/",
        ex -> {
          requests.incrementAndGet();
          String ico = ex.getRequestURI().getPath().substring("/ares/".length());
          int status = 200;
          byte[] out = BODY.getBytes(StandardCharsets.UTF_8);
          if (failuresLeft.getAndDecrement() > 0) {
            status = 429;
            out = new byte[0];
          } else if (ico.equals("99999999")) {
            status = 404;
            out = new byte[0];
          }
          ex.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
          if (out.length > 0) {
            ex.getResponseBody().write(out);
          }
          ex.close();
        });
    server.start();
    base = "http://127.0.0.1:" + server.getAddress().getPort() + "/ares/";
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private AresClient client(Path cache) {
    return new AresClient(base, cache, Duration.ofMillis(10), 4, Duration.ofMillis(5));
  }

  @Test
  void fetchesParsesAndCaches(@TempDir Path cache) throws Exception {
    var c = client(cache);
    var s = c.fetch("00000301").orElseThrow();
    assertThat(s.name()).isEqualTo("Test s.r.o.");
    assertThat(s.seatAddressText()).isEqualTo("Dlouhá 5, 110 00 Praha");
    assertThat(s.regionCode()).isEqualTo("19");
    assertThat(s.districtCode()).isEqualTo("3100");
    assertThat(s.municipalityCode()).isEqualTo("554782");
    assertThat(s.ruianAddressCode()).isEqualTo("123456");
    assertThat(s.legalFormCode()).isEqualTo("112");
    assertThat(s.active()).isTrue();
    assertThat(requests).hasValue(1);

    assertThat(client(cache).fetch("00000301")).contains(s);
    assertThat(requests).hasValue(1);
  }

  @Test
  void retriesOn429(@TempDir Path cache) throws Exception {
    failuresLeft.set(2);
    assertThat(client(cache).fetch("00000301")).isPresent();
    assertThat(requests).hasValue(3);
  }

  @Test
  void givesUpAfterMaxAttempts(@TempDir Path cache) {
    failuresLeft.set(100);
    assertThatThrownBy(() -> client(cache).fetch("00000301")).isInstanceOf(IOException.class);
    assertThat(requests).hasValue(4);
  }

  @Test
  void notFoundIsCachedToo(@TempDir Path cache) throws Exception {
    var c = client(cache);
    assertThat(c.fetch("99999999")).isEmpty();
    assertThat(c.fetch("99999999")).isEmpty();
    assertThat(requests).hasValue(1);
  }

  @Test
  void throttlesRequests(@TempDir Path cache) throws Exception {
    var c = new AresClient(base, cache, Duration.ofMillis(150), 2, Duration.ofMillis(5));
    long t0 = System.nanoTime();
    c.fetch("00000301");
    c.fetch("00000302");
    assertThat(Duration.ofNanos(System.nanoTime() - t0))
        .isGreaterThanOrEqualTo(Duration.ofMillis(140));
  }
}
