package cz.jobsearcher.app.imports;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import cz.jobsearcher.app.imports.ImportService.Status;
import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardContext;
import cz.jobsearcher.boards.BoardLocation;
import cz.jobsearcher.boards.BoardReadResult;
import cz.jobsearcher.boards.BoardReader;
import cz.jobsearcher.store.DataExporter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.slf4j.LoggerFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/**
 * One import run end to end against local stubs of MPSV and ARES (no real network), a PostGIS
 * container and a fictional private config. Fictional data only.
 */
class ImportServiceTest {
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  static {
    PG.start();
  }

  static final String ETAG = "\"v1\"";
  static final String MODIFIED = "Thu, 17 Dec 2026 22:09:32 GMT";

  @TempDir Path dir;
  DataSource ds;
  HttpServer mpsv;
  HttpServer ares;
  Path config;
  Path tmp;
  Path privateConfigFile;

  final AtomicInteger mpsvHits = new AtomicInteger();
  final AtomicInteger aresHits = new AtomicInteger();
  volatile String body;
  volatile int failuresLeft;
  volatile CountDownLatch gate;

  @BeforeEach
  void setUp() throws Exception {
    var d = new PGSimpleDataSource();
    d.setUrl(PG.getJdbcUrl());
    d.setUser(PG.getUsername());
    d.setPassword(PG.getPassword());
    ds = d;
    sql("drop schema public cascade; create schema public");
    DataExporter.migrate(ds);
    sql(
        "insert into company (ico, name, natural_person, min_employees, municipality_code,"
            + " municipality_name, origin) values ('00000001','Zorbex s.r.o.',false,10,'999999',"
            + "'Testov','area_list')");
    privateConfigFile = dir.resolve("private.properties");
    Files.writeString(
        privateConfigFile,
        "score.languagePattern=volapük\\\\w*|volapuk\nscore.languageCodes=volJ\n"
            + "score.titlePositive=welder\n",
        StandardCharsets.UTF_8);
    tmp = Files.createDirectory(dir.resolve("tmp"));
    body =
        "{\"polozky\":["
            + ad(1, "Welder", "00000001", "Zorbex s.r.o.", "999999")
            + ","
            + ad(2, "Fitter", "00000077", "Quillon Works s.r.o.", "999999")
            + ","
            + ad(3, "Packer", "00000001", "Zorbex s.r.o.", "999888")
            + "]}";
    failuresLeft = 0;
    gate = null;
    mpsvHits.set(0);
    aresHits.set(0);

    mpsv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    mpsv.createContext("/volna-mista.json", this::serveMpsv);
    mpsv.start();
    ares = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    ares.createContext(
        "/ares/",
        ex -> {
          aresHits.incrementAndGet();
          String ico = ex.getRequestURI().getPath().substring("/ares/".length());
          byte[] b =
              ("{\"ico\":\""
                      + ico
                      + "\",\"obchodniJmeno\":\"Official "
                      + ico
                      + " s.r.o.\",\"sidlo\":{\"kodObce\":999999,\"nazevObce\":\"Testov\"},"
                      + "\"pravniForma\":\"112\","
                      + "\"seznamRegistraci\":{\"stavZdrojeRes\":\"AKTIVNI\"}}")
                  .getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, b.length);
          ex.getResponseBody().write(b);
          ex.close();
        });
    ares.start();
  }

  @AfterEach
  void stop() {
    mpsv.stop(0);
    ares.stop(0);
  }

  void serveMpsv(HttpExchange ex) throws IOException {
    mpsvHits.incrementAndGet();
    CountDownLatch g = gate;
    if (g != null) {
      try {
        g.await(10, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    if (failuresLeft > 0) {
      failuresLeft--;
      ex.sendResponseHeaders(503, -1);
      ex.close();
      return;
    }
    ex.getResponseHeaders().add("ETag", ETAG);
    ex.getResponseHeaders().add("Last-Modified", MODIFIED);
    if (ETAG.equals(ex.getRequestHeaders().getFirst("If-None-Match"))) {
      ex.sendResponseHeaders(304, -1);
    } else {
      byte[] b = body.getBytes(StandardCharsets.UTF_8);
      ex.sendResponseHeaders(200, b.length);
      ex.getResponseBody().write(b);
    }
    ex.close();
  }

  static String ad(int id, String title, String ico, String name, String town) {
    return "{\"portalId\":"
        + id
        + ",\"pozadovanaProfese\":{\"cs\":\""
        + title
        + "\"},\"zamestnavatel\":{\"ico\":\""
        + ico
        + "\",\"nazev\":\""
        + name
        + "\"},\"mistoVykonuPrace\":{\"typMistaVykonuPrace\":{\"id\":\"TypMistaVykonuPrace/obec\"},"
        + "\"obec\":{\"id\":\"Obec/"
        + town
        + "\"}}}";
  }

  ImportService service(boolean enabled, String privateConfig, long maxBytes) {
    return service(enabled, privateConfig, maxBytes, List.of());
  }

  ImportService service(
      boolean enabled, String privateConfig, long maxBytes, List<BoardReader> readers) {
    var props =
        new ImportProperties(
            enabled,
            "-",
            privateConfig,
            "http://127.0.0.1:" + mpsv.getAddress().getPort() + "/volna-mista.json",
            maxBytes,
            Duration.ofSeconds(2),
            Duration.ofSeconds(5),
            Duration.ofMillis(20),
            tmp.toString(),
            "http://127.0.0.1:" + ares.getAddress().getPort() + "/ares/",
            300,
            Duration.ofMillis(5),
            Duration.ofDays(7));
    return new ImportService(ds, props, Clock.systemUTC(), readers);
  }

  ImportService service() {
    return service(true, privateConfigFile.toString(), 1_000_000);
  }

  // ---------------------------------------------------------------- tests

  @Test
  void disabledByDefaultNeverTouchesTheNetwork() throws Exception {
    var out = service(false, privateConfigFile.toString(), 1_000_000).run("manual");
    assertThat(out.status()).isEqualTo(Status.DISABLED);
    assertThat(mpsvHits).hasValue(0);
    assertThat(count("select count(*) from crawl_run")).isZero();
    // the manual button refuses too
    assertThat(service(false, "", 1).startManual().status()).isEqualTo(Status.DISABLED);
  }

  @Test
  void refusesToRunWithoutPrivateConfig_withAClearLogLine_andDoesNotDownload() throws Exception {
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    var logger = (Logger) LoggerFactory.getLogger(ImportService.class);
    logger.addAppender(appender);
    try {
      for (String unset : new String[] {null, "", "  "}) {
        assertThat(service(true, unset, 1_000_000).run("schedule").status())
            .isEqualTo(Status.NOT_CONFIGURED);
      }
      var missing = service(true, dir.resolve("nope.properties").toString(), 1_000_000).run("x");
      assertThat(missing.status()).isEqualTo(Status.NOT_CONFIGURED);
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list)
        .anyMatch(e ->
            e.getLevel() == Level.ERROR
                && e.getFormattedMessage().contains("JOBSEARCHER_PRIVATE_CONFIG is not set")
                && e.getFormattedMessage().contains("refuses to run"));
    assertThat(mpsvHits).hasValue(0);
    assertThat(count("select count(*) from crawl_run")).isZero();
  }

  @Test
  void firstRunLoadsTheAreaOnly_thenTheSecondGets304AndDoesNothing() throws Exception {
    var svc = service();
    var first = svc.run("schedule");

    assertThat(first.status()).isEqualTo(Status.LOADED);
    assertThat(mpsvHits).hasValue(1);
    assertThat(count("select count(*) from job_ad")).isEqualTo(2); // the third ad is out of area
    assertThat(count("select count(*) from job_score")).isEqualTo(2); // the scorer ran
    assertThat(scalar("select origin || '|' || name from company where ico = '00000077'"))
        .isEqualTo("job_ad_employer|Official 00000077 s.r.o.");
    assertThat(aresHits).hasValue(1);
    assertThat(
            scalar(
                "select status || '|' || unchanged || '|' || etag || '|' || http_requests || '|' ||"
                    + " ares_lookups || '|' || ares_requests || '|' || ares_errors || '|' ||"
                    + " ads_seen || '|' || ads_new || '|' || ads_changed || '|' || ads_closed"
                    + " || '|' || triggered_by || '|' || (source_last_modified at time zone 'utc')"
                    + " from crawl_run where id = "
                    + first.runId()))
        .isEqualTo("ok|false|\"v1\"|1|1|1|0|3|2|0|0|schedule|2026-12-17 22:09:32");
    assertThat(tmp).isEmptyDirectory();

    // night two: the stored ETag makes the server answer 304
    var second = svc.run("schedule");
    assertThat(second.status()).isEqualTo(Status.UNCHANGED);
    assertThat(mpsvHits).hasValue(2);
    assertThat(aresHits).hasValue(1);
    assertThat(
            scalar(
                "select status || '|' || unchanged || '|' || etag || '|' || http_requests || '|' ||"
                    + " coalesce(ads_seen::text, '-') || '|' || (source_last_modified at time zone"
                    + " 'utc') from crawl_run where id = "
                    + second.runId()))
        .isEqualTo("ok|true|\"v1\"|1|-|2026-12-17 22:09:32");
    assertThat(count("select count(*) from job_ad")).isEqualTo(2);
    assertThat(count("select count(*) from crawl_run")).isEqualTo(2);
  }

  @Test
  void aServerErrorIsRetriedOnceAndTheRunStillLoads() throws Exception {
    failuresLeft = 1;
    var out = service().run("manual");
    assertThat(out.status()).isEqualTo(Status.LOADED);
    assertThat(mpsvHits).hasValue(2);
    assertThat(scalar("select http_requests from crawl_run where id = " + out.runId()))
        .isEqualTo("2");
    assertThat(scalar("select triggered_by from crawl_run where id = " + out.runId()))
        .isEqualTo("manual");
  }

  @Test
  void twoServerErrorsFailTheRunWithTheErrorRecorded_andALaterRunRecovers() throws Exception {
    failuresLeft = 5;
    var out = service().run("schedule");
    assertThat(out.status()).isEqualTo(Status.FAILED);
    assertThat(mpsvHits).hasValue(2);
    assertThat(
            scalar(
                "select status || '|' || http_requests || '|' || error from crawl_run where id = "
                    + out.runId()))
        .startsWith("failed|2|")
        .contains("HTTP 503");
    assertThat(count("select count(*) from job_ad")).isZero();
    assertThat(tmp).isEmptyDirectory();

    failuresLeft = 0;
    assertThat(service().run("schedule").status()).isEqualTo(Status.LOADED);
  }

  @Test
  void theSizeCapFailsTheRunAndLoadsNothing() throws Exception {
    var out = service(true, privateConfigFile.toString(), 50).run("schedule");
    assertThat(out.status()).isEqualTo(Status.FAILED);
    assertThat(scalar("select error from crawl_run where id = " + out.runId()))
        .contains("over the cap");
    assertThat(count("select count(*) from job_ad")).isZero();
    assertThat(mpsvHits).hasValue(1);
    assertThat(tmp).isEmptyDirectory();
  }

  @Test
  void anEmptyAreaFailsTheRunInsteadOfClosingEverything() throws Exception {
    sql("update company set municipality_code = null");
    var out = service().run("schedule");
    assertThat(out.status()).isEqualTo(Status.FAILED);
    assertThat(scalar("select error from crawl_run where id = " + out.runId()))
        .contains("area is empty");
  }

  @Test
  void aPostgresAdvisoryLockStopsASecondRun() throws Exception {
    try (Connection other = ds.getConnection()) {
      try (PreparedStatement ps = other.prepareStatement("select pg_advisory_lock(?)")) {
        ps.setLong(1, ImportService.LOCK_KEY);
        ps.execute();
      }
      var out = service().run("manual");
      assertThat(out.status()).isEqualTo(Status.ALREADY_RUNNING);
      assertThat(mpsvHits).hasValue(0);
      assertThat(count("select count(*) from crawl_run")).isZero();
      try (PreparedStatement ps = other.prepareStatement("select pg_advisory_unlock(?)")) {
        ps.setLong(1, ImportService.LOCK_KEY);
        ps.execute();
      }
    }
    assertThat(service().run("manual").status()).isEqualTo(Status.LOADED);
    // and the lock is released after a run: another connection can take it
    try (Connection other = ds.getConnection();
        PreparedStatement ps = other.prepareStatement("select pg_try_advisory_lock(?)")) {
      ps.setLong(1, ImportService.LOCK_KEY);
      try (ResultSet rs = ps.executeQuery()) {
        rs.next();
        assertThat(rs.getBoolean(1)).isTrue();
      }
    }
  }

  @Test
  void aRunInProgressRefusesAScheduledAndAManualRunOfTheSameProcess() throws Exception {
    gate = new CountDownLatch(1);
    var svc = service();
    CompletableFuture<ImportService.Outcome> slow =
        CompletableFuture.supplyAsync(() -> svc.run("schedule"));
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (mpsvHits.get() == 0 && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }
    assertThat(svc.isRunning()).isTrue();
    assertThat(svc.run("manual").status()).isEqualTo(Status.ALREADY_RUNNING);
    assertThat(svc.startManual().status()).isEqualTo(Status.ALREADY_RUNNING);
    gate.countDown();
    assertThat(slow.get(30, TimeUnit.SECONDS).status()).isEqualTo(Status.LOADED);
    assertThat(mpsvHits).hasValue(1);
    assertThat(count("select count(*) from crawl_run")).isEqualTo(1);
  }

  @Test
  void aRunThatDiedWithItsProcessIsClosedAsFailedByTheNextRun() throws Exception {
    sql("insert into crawl_run (source_code, status) values ('mpsv', 'running')");
    assertThat(service().run("schedule").status()).isEqualTo(Status.LOADED);
    assertThat(scalar("select status || '|' || error from crawl_run order by id limit 1"))
        .startsWith("failed|interrupted");
  }

  @Test
  void theTempDirectoryIsEmptyAfterEveryOutcome() throws Exception {
    service().run("a");
    service().run("b");
    try (Stream<Path> files = Files.list(tmp)) {
      assertThat(files).isEmpty();
    }
  }

  // ---------------------------------------------------------------- boards

  static BoardAd boardAd(String id, String title, String town) {
    return new BoardAd(
        id,
        "https://jobs.example.test/ad/" + id,
        title,
        "Zorbex s.r.o.",
        null,
        "Plain text.",
        List.of(new BoardLocation(town, null, null)),
        null,
        null,
        null,
        List.of(),
        null,
        null,
        JsonMapper.builder().build().createObjectNode());
  }

  static BoardReader reader(String code, ThrowingRead read) {
    return new BoardReader() {
      @Override
      public String sourceCode() {
        return code;
      }

      @Override
      public BoardReadResult read(BoardContext ctx) throws IOException, InterruptedException {
        return read.read(ctx);
      }
    };
  }

  interface ThrowingRead {
    BoardReadResult read(BoardContext ctx) throws IOException, InterruptedException;
  }

  ImportService serviceWith(List<BoardReader> readers) {
    return service(true, privateConfigFile.toString(), 1_000_000, readers);
  }

  void enableBoards(String enabled) throws IOException {
    Files.writeString(
        privateConfigFile,
        Files.readString(privateConfigFile)
            + "boards.enabled="
            + enabled
            + "\nboards.jenprace.listingUrls=https://jobs.example.test/l?page={page}\n"
            + "boards.easyprace.listingUrls=https://jobs.example.test/e?page={page}\n"
            + "boards.dobraprace.listingUrls=https://jobs.example.test/d?page={page}\n",
        StandardCharsets.UTF_8);
  }

  @Test
  void enabledBoardsRunAfterMpsvEachInItsOwnRun_aFailingBoardDoesNotStopTheNext() throws Exception {
    enableBoards("jenprace,easyprace,dobraprace");
    var seenContext = new java.util.concurrent.atomic.AtomicReference<BoardContext>();
    var readers =
        List.of(
            reader(
                "jenprace",
                ctx -> {
                  seenContext.set(ctx);
                  return new BoardReadResult(
                      List.of(boardAd("j1", "Packer", "Testov - Střed")),
                      java.util.Set.of("j1", "j2"),
                      java.util.Set.of(),
                      true,
                      2,
                      1,
                      List.of("one warning"));
                }),
            reader(
                "easyprace",
                ctx -> {
                  throw new IOException("boom");
                }));
    // dobraprace is enabled but has no reader: skipped with a warning
    var out = serviceWith(readers).run("schedule");

    assertThat(out.status()).isEqualTo(Status.LOADED);
    assertThat(seenContext.get().listingUrls())
        .containsExactly("https://jobs.example.test/l?page={page}");
    assertThat(seenContext.get().maxListingPages()).isEqualTo(30);
    assertThat(seenContext.get().maxDetails()).isEqualTo(300);
    assertThat(seenContext.get().localityInArea().test("Testov - Střed")).isTrue();
    assertThat(seenContext.get().localityInArea().test("Celá ČR")).isFalse();
    assertThat(
            scalar(
                "select status || '|' || ads_seen || '|' || ads_new || '|' || complete || '|' ||"
                    + " http_requests || '|' || coalesce(error, '') from crawl_run"
                    + " where source_code = 'jenprace'"))
        .startsWith("ok|2|1|true|0|1 warning(s): one warning");
    assertThat(
            scalar(
                "select status || '|' || complete || '|' || error from crawl_run"
                    + " where source_code = 'easyprace'"))
        .startsWith("failed|false|java.io.IOException: boom");
    assertThat(count("select count(*) from crawl_run where source_code = 'dobraprace'")).isZero();
    assertThat(count("select count(*) from job_ad where source_code = 'jenprace'")).isEqualTo(1);
    // the scorer ran once for everything: every open job has a score
    assertThat(count("select count(*) from job_score")).isEqualTo(3);
  }

  @Test
  void boardsRunEvenWhenMpsvAnswers304_andNoKeysMeansNoBoardRuns() throws Exception {
    var plain = serviceWith(List.of(reader("jenprace", ctx -> null)));
    assertThat(plain.run("schedule").status()).isEqualTo(Status.LOADED);
    assertThat(count("select count(*) from crawl_run where source_code <> 'mpsv'")).isZero();

    enableBoards("jenprace");
    var empty =
        new BoardReadResult(
            List.of(boardAd("j1", "Packer", "Testov")),
            java.util.Set.of("j1"),
            java.util.Set.of(),
            false,
            1,
            1,
            List.of());
    var svc = serviceWith(List.of(reader("jenprace", ctx -> empty)));
    assertThat(svc.run("schedule").status()).isEqualTo(Status.UNCHANGED);
    assertThat(count("select count(*) from job_ad where source_code = 'jenprace'")).isEqualTo(1);
    assertThat(scalar("select complete from crawl_run where source_code = 'jenprace'"))
        .isEqualTo("f");
  }

  // ---------------------------------------------------------------- jdbc

  private long count(String sql) throws SQLException {
    return Long.parseLong(scalar(sql));
  }

  private String scalar(String sql) throws SQLException {
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      return rs.next() ? rs.getString(1) : null;
    }
  }

  private void sql(String sql) throws SQLException {
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement()) {
      st.execute(sql);
    }
  }
}
