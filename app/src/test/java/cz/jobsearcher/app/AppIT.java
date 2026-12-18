package cz.jobsearcher.app;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.store.DataBundle;
import cz.jobsearcher.store.Fixtures;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole service over real HTTP against a PostGIS container. */
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "jobsearcher.api.token=" + ApiTokenFilterTest.TOKEN,
      "jobsearcher.upload.max-request-bytes=1048576",
      "jobsearcher.upload.max-entry-bytes=262144",
      "jobsearcher.upload.max-total-bytes=524288"
    })
class AppIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", PG::getJdbcUrl);
    r.add("spring.datasource.username", PG::getUsername);
    r.add("spring.datasource.password", PG::getPassword);
  }

  @Value("${local.server.port}")
  int port;

  @TempDir Path tmp;

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private HttpResponse<byte[]> call(String method, String path, String auth, byte[] body)
      throws Exception {
    var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    if (auth != null) {
      b.header("Authorization", auth);
    }
    b.header("Content-Type", "application/zip");
    b.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofByteArray(body));
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  private static final String OK = "Bearer " + ApiTokenFilterTest.TOKEN;

  private static byte[] zip(String name, byte[] content) throws IOException {
    var bos = new ByteArrayOutputStream();
    try (var z = new ZipOutputStream(bos)) {
      z.putNextEntry(new ZipEntry(name));
      z.write(content);
      z.closeEntry();
    }
    return bos.toByteArray();
  }

  private static long uploadTempDirs() throws IOException {
    try (Stream<Path> s = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
      return s.filter(p -> p.getFileName().toString().startsWith("jobsearcher-upload-")).count();
    }
  }

  @Test
  @Order(1)
  void healthIsOpenEverythingElseNeedsTheToken() throws Exception {
    assertThat(call("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
    for (String path : new String[] {"/api/data/summary", "/api/data/download", "/nope"}) {
      assertThat(call("GET", path, null, null).statusCode()).as(path).isEqualTo(401);
      assertThat(call("GET", path, "Bearer wrong-wrong-wrong-wrong", null).statusCode())
          .as(path)
          .isEqualTo(401);
    }
    assertThat(call("POST", "/api/data/upload", null, new byte[] {1}).statusCode()).isEqualTo(401);
    assertThat(call("GET", "/api/data/summary", OK, null).statusCode()).isEqualTo(200);
    // UI paths are not opened by the bearer token (no UI password is set here: 503, not data)
    for (String path : new String[] {"/", "/admin", "/nabidka/1"}) {
      assertThat(call("GET", path, OK, null).statusCode()).as(path).isEqualTo(503);
    }
  }

  @Test
  @Order(2)
  void rejectsBadUploadsWithoutTouchingTheDatabaseOrLeavingFiles() throws Exception {
    long before = uploadTempDirs();
    byte[] ok = "{}".getBytes(StandardCharsets.UTF_8);

    assertThat(call("POST", "/api/data/upload", OK, zip("../evil.json", ok)).statusCode())
        .isEqualTo(400);
    assertThat(call("POST", "/api/data/upload", OK, zip("/etc/cron.d/x", ok)).statusCode())
        .isEqualTo(400);
    assertThat(call("POST", "/api/data/upload", OK, zip("config/poc.properties", ok)).statusCode())
        .isEqualTo(400);
    assertThat(call("POST", "/api/data/upload", OK, zip("res/res.csv", ok)).statusCode())
        .isEqualTo(400);
    assertThat(call("POST", "/api/data/upload", OK, "not a zip".getBytes()).statusCode())
        .isEqualTo(400);
    // one entry over the entry cap (262144), compresses to almost nothing
    assertThat(
            call("POST", "/api/data/upload", OK, zip("ares-cache/00000001.json", new byte[300_000]))
                .statusCode())
        .isEqualTo(413);
    // request body over the request cap (1 MiB)
    var big = new byte[2 << 20];
    new java.util.Random(1).nextBytes(big);
    var resp = call("POST", "/api/data/upload", OK, big);
    assertThat(resp.statusCode()).isEqualTo(413);

    assertThat(uploadTempDirs()).isEqualTo(before);
    var summary = JSON.readTree(call("GET", "/api/data/summary", OK, null).body());
    assertThat(summary.path("tables").path("company").asLong()).isZero();
  }

  @Test
  @Order(3)
  void uploadThenSummaryThenDownloadRoundTrips() throws Exception {
    Path data = tmp.resolve("data");
    Files.createDirectories(data);
    Fixtures.write(data);
    var bos = new ByteArrayOutputStream();
    DataBundle.write(data, bos);
    long before = uploadTempDirs();

    var up = call("POST", "/api/data/upload", OK, bos.toByteArray());
    assertThat(up.statusCode()).isEqualTo(200);
    JsonNode result = JSON.readTree(up.body());
    assertThat(result.path("verify").path("ok").asBoolean()).isTrue();
    assertThat(result.path("exported").path("company").asLong()).isEqualTo(2);
    assertThat(result.path("exported").path("search_response").asLong()).isEqualTo(2);
    assertThat(result.path("verify").path("mismatches")).isEmpty();
    assertThat(uploadTempDirs()).isEqualTo(before);

    var summary = JSON.readTree(call("GET", "/api/data/summary", OK, null).body()).path("tables");
    assertThat(summary.path("company").asLong()).isEqualTo(2);
    assertThat(summary.path("website_match").asLong()).isEqualTo(4);
    assertThat(summary.path("match_candidate").asLong()).isEqualTo(2);

    var down = call("GET", "/api/data/download", OK, null);
    assertThat(down.statusCode()).isEqualTo(200);
    assertThat(down.headers().firstValue("Content-Type")).hasValue("application/zip");
    Path out = tmp.resolve("out");
    Files.createDirectories(out);
    DataBundle.extract(new ByteArrayInputStream(down.body()), out, DataBundle.Limits.DEFAULT);
    assertThat(DataBundle.listFiles(out))
        .contains(
            "companies/companies.jsonl",
            "ares-cache/00000002.404",
            "match-cache/search/brave/aaaa.json",
            "validation/v2/results.jsonl");
    assertThat(JSON.readTree(Files.readString(out.resolve("match-cache/search/brave/aaaa.json"))))
        .isEqualTo(
            JSON.readTree(Files.readString(data.resolve("match-cache/search/brave/aaaa.json"))));

    // uploading again is idempotent
    assertThat(call("POST", "/api/data/upload", OK, bos.toByteArray()).statusCode()).isEqualTo(200);
    assertThat(
            JSON.readTree(call("GET", "/api/data/summary", OK, null).body())
                .path("tables")
                .path("company")
                .asLong())
        .isEqualTo(2);
  }

  @Test
  @Order(4)
  void uploadCarriesTheFreshSetPhase2SearchesAndJobSources() throws Exception {
    Path data = tmp.resolve("data-extra");
    Files.createDirectories(data);
    Fixtures.write(data);
    Fixtures.writeExtra(data);
    var bos = new ByteArrayOutputStream();
    DataBundle.write(data, bos);

    var up = call("POST", "/api/data/upload", OK, bos.toByteArray());
    assertThat(up.statusCode()).isEqualTo(200);
    JsonNode result = JSON.readTree(up.body());
    assertThat(result.path("verify").path("ok").asBoolean()).isTrue();
    assertThat(result.path("exported").path("job_source").asLong()).isEqualTo(2);
    assertThat(result.path("exported").path("sample_company").asLong()).isEqualTo(5);
    assertThat(result.path("exported").path("search_response").asLong()).isEqualTo(5);

    var down = call("GET", "/api/data/download", OK, null);
    Path out = tmp.resolve("out-extra");
    Files.createDirectories(out);
    DataBundle.extract(new ByteArrayInputStream(down.body()), out, DataBundle.Limits.DEFAULT);
    assertThat(DataBundle.listFiles(out))
        .contains(
            "validation/fresh/sample.csv",
            "validation/fresh/chrome/results.jsonl",
            "validation/fresh/report-chrome.md",
            "match-cache-chrome/search/seznam-chrome/dddd.json",
            "phase2/aggregator-search/01.json",
            "phase2/job-sources.csv");
  }
}
