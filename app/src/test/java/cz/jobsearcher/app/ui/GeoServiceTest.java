package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import cz.jobsearcher.app.geo.GeoProperties;
import cz.jobsearcher.app.geo.GeoService;
import cz.jobsearcher.app.geo.RuianClient;
import cz.jobsearcher.app.imports.ImportProperties;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The geocoder against a local fake of the RUIAN service. Fictional codes and places. */
class GeoServiceTest extends UiTestBase {
  private record Seen(String path, String query, String agent, long at) {}

  private HttpServer server;
  private final List<Seen> seen = Collections.synchronizedList(new ArrayList<>());
  private volatile int status = 200;

  @BeforeEach
  void startFake() throws Exception {
    jdbc.execute("truncate geo_point");
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        ex -> {
          String query = ex.getRequestURI().getRawQuery();
          seen.add(
              new Seen(
                  ex.getRequestURI().getPath(),
                  query,
                  ex.getRequestHeaders().getFirst("User-Agent"),
                  System.nanoTime()));
          byte[] body =
              answer(ex.getRequestURI().getPath(), query).getBytes(StandardCharsets.UTF_8);
          ex.getResponseHeaders().add("Content-Type", "application/json");
          ex.sendResponseHeaders(status, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    server.start();
  }

  @AfterEach
  void stopFake() {
    server.stop(0);
  }

  /** Address points exist for codes starting with 1 (lat = 50 + code/1e6, lon = 15); others not. */
  private static String answer(String path, String query) {
    Matcher m = Pattern.compile("kod\\+in\\+\\(([0-9,]*)\\)").matcher(query);
    m.find();
    List<String> features = new ArrayList<>();
    for (String code : m.group(1).split(",")) {
      if (path.endsWith("/1/query") && code.startsWith("1")) {
        double lat = 50 + Integer.parseInt(code) / 1e6;
        features.add(
            "{\"attributes\":{\"kod\":" + code + "},\"geometry\":{\"x\":15.0,\"y\":" + lat + "}}");
      } else if (path.endsWith("/12/query") && code.startsWith("5")) {
        // a 0.2 x 0.4 degree rectangle: centroid lat 50.1, lon 15.2 (first point repeated)
        features.add(
            "{\"attributes\":{\"kod\":"
                + code
                + "},\"geometry\":{\"rings\":[[[15.0,50.0],[15.0,50.2],[15.4,50.2],[15.4,50.0],"
                + "[15.0,50.0]]]}}");
      }
    }
    return "{\"features\":[" + String.join(",", features) + "]}";
  }

  private GeoService service(int maxRequests, int batch, Duration interval, Instant now) {
    var props =
        new GeoProperties(
            null,
            "http://127.0.0.1:" + server.getAddress().getPort() + "/arcgis",
            maxRequests,
            interval,
            Duration.ofDays(30),
            batch,
            batch,
            null,
            Duration.ofSeconds(5));
    var importProps =
        new ImportProperties(
            true, null, null, null, 0, null, null, null, null, null, 0, null, null);
    return new GeoService(
        JdbcClient.create(jdbc),
        new RuianClient(props),
        props,
        importProps,
        Clock.fixed(now, ZoneOffset.UTC));
  }

  private void job(String town, String address) {
    seed.town(town, "Testov");
    long job = seed.job(Seed.ad().town(town));
    jdbc.update(
        "update job_ad_location set ruian_address_code = ? where ad_id in"
            + " (select id from job_ad where job_id = ?)",
        address,
        job);
  }

  private Double lat(String kind, String code) {
    return jdbc.queryForObject(
        "select lat from geo_point where kind = ? and code = ?", Double.class, kind, code);
  }

  @Test
  void storesAddressAndMunicipalityPointsAndRemembersFailures() {
    job("500001", "100001");
    job("500002", "900002"); // the service does not know this address
    job("900003", null); // nor this municipality

    var result = service(50, 100, Duration.ofMillis(1), NOW).run();

    assertThat(result.aborted()).isFalse();
    assertThat(result.requests()).isEqualTo(2);
    assertThat(lat("address", "100001")).isEqualTo(50.100001);
    assertThat(lat("municipality", "500001"))
        .isCloseTo(50.1, org.assertj.core.data.Offset.offset(1e-9));
    assertThat(jdbc.queryForObject("select lon from geo_point where code = '500001'", Double.class))
        .isCloseTo(15.2, org.assertj.core.data.Offset.offset(1e-9));
    assertThat(lat("address", "900002")).isNull();
    assertThat(lat("municipality", "900003")).isNull();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from geo_point where kind = 'address'", Integer.class))
        .isEqualTo(2);
  }

  @Test
  void aFailedLookupIsRetriedOnlyAfterThirtyDays() {
    job("500001", "900002");
    service(50, 100, Duration.ofMillis(1), NOW).run();
    int first = seen.size();

    service(50, 100, Duration.ofMillis(1), NOW.plus(Duration.ofDays(29))).run();
    assertThat(seen).hasSize(first);

    service(50, 100, Duration.ofMillis(1), NOW.plus(Duration.ofDays(31))).run();
    assertThat(seen.size()).isGreaterThan(first);
  }

  @Test
  void aFoundPointIsNeverAskedForAgain() {
    job("500001", "100001");
    service(50, 100, Duration.ofMillis(1), NOW).run();
    int first = seen.size();
    service(50, 100, Duration.ofMillis(1), NOW.plus(Duration.ofDays(100))).run();
    assertThat(seen).hasSize(first);
  }

  @Test
  void aRunIsCappedAndPacedAndIdentifiesItself() {
    job("500001", "100001");
    job("500002", "100002");
    job("500003", "100003");

    // batch size 1: 3 municipalities + 3 addresses would need 6 requests; the cap is 4
    var result = service(4, 1, Duration.ofMillis(120), NOW).run();

    assertThat(result.requests()).isEqualTo(4);
    assertThat(seen).hasSize(4);
    for (int i = 1; i < seen.size(); i++) {
      assertThat(seen.get(i).at() - seen.get(i - 1).at()).isGreaterThanOrEqualTo(100_000_000L);
    }
    assertThat(seen).allSatisfy(s -> assertThat(s.agent()).isEqualTo("job-searcher-crawler/0.1"));
    assertThat(seen).allSatisfy(s -> assertThat(s.query()).contains("outSR=4326"));
  }

  @Test
  void aServerErrorStopsTheRunAndStoresNothingForTheBatch() {
    job("500001", "100001");
    status = 500;
    var result = service(50, 100, Duration.ofMillis(1), NOW).run();
    assertThat(result.aborted()).isTrue();
    assertThat(jdbc.queryForObject("select count(*) from geo_point", Integer.class)).isZero();
  }

  @Test
  void closedAdsAreNotGeocoded() {
    job("500001", "100001");
    jdbc.update("update job_ad set closed_at = now()");
    var result = service(50, 100, Duration.ofMillis(1), NOW).run();
    assertThat(result.requests()).isZero();
  }

  @Test
  void aCodeThatIsNotDigitsIsNeverSentAndIsStoredAsFailed() {
    job("500001", "1;drop");
    service(50, 100, Duration.ofMillis(1), NOW).run();
    assertThat(seen).noneMatch(s -> s.query().contains("drop"));
    assertThat(
            jdbc.queryForObject(
                "select count(*) from geo_point where code = '1;drop' and lat is null",
                Integer.class))
        .isEqualTo(1);
  }
}
