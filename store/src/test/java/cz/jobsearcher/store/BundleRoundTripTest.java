package cz.jobsearcher.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

/** data dir -> bundle -> extract -> export -> DB -> bundle -> extract equals the original. */
@Testcontainers
class BundleRoundTripTest {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  @TempDir Path tmp;
  DataSource ds;

  @BeforeEach
  void setUp() throws Exception {
    var d = new PGSimpleDataSource();
    d.setUrl(PG.getJdbcUrl());
    d.setUser(PG.getUsername());
    d.setPassword(PG.getPassword());
    d.setReWriteBatchedInserts(true);
    ds = d;
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement()) {
      st.execute("drop schema public cascade; create schema public");
    }
  }

  private Path bundleToDir(byte[] zip, String name) throws Exception {
    Path dir = tmp.resolve(name);
    Files.createDirectories(dir);
    DataBundle.extract(new ByteArrayInputStream(zip), dir, DataBundle.Limits.DEFAULT);
    return dir;
  }

  private byte[] download() {
    var bos = new ByteArrayOutputStream();
    BundleWriter.write(ds, bos);
    return bos.toByteArray();
  }

  @Test
  void downloadIsTheInverseOfUpload() throws Exception {
    Path data = tmp.resolve("data");
    Files.createDirectories(data);
    Fixtures.write(data);

    // upload
    var up = new ByteArrayOutputStream();
    DataBundle.write(data, up);
    Path uploaded = bundleToDir(up.toByteArray(), "uploaded");
    DataExporter.exportAll(uploaded, ds);
    assertThat(DataExporter.verify(uploaded, ds).ok()).isTrue();

    // download
    Path down = bundleToDir(download(), "downloaded");

    // the bundle holds exactly the exporter's files; truth-part2 only had a losing row
    var expected = new java.util.TreeSet<>(DataBundle.listFiles(uploaded));
    expected.remove("validation/truth-part2.csv");
    var actual = DataBundle.listFiles(down);
    assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);

    for (String f : actual) {
      if (f.endsWith(".404")) {
        assertThat(Files.size(down.resolve(f))).isZero();
      } else if (f.endsWith(".json")) {
        assertThat(json(down, f)).as(f).isEqualTo(json(uploaded, f));
      } else if (f.endsWith(".jsonl")) {
        assertThat(jsonLines(down, f)).as(f).isEqualTo(jsonLines(uploaded, f));
      } else if (f.endsWith(".csv") && !f.contains("truth-")) {
        assertThat(Csv.read(down.resolve(f))).as(f).isEqualTo(Csv.read(uploaded.resolve(f)));
      } else if (f.endsWith(".md")) {
        assertThat(Files.readString(down.resolve(f)))
            .as(f)
            .isEqualTo(Files.readString(uploaded.resolve(f)));
      }
    }
    // truth labels: the same effective rows (first labelled row wins, source file kept)
    assertThat(DataExporter.truthRows(down)).isEqualTo(DataExporter.truthRows(uploaded));
    // search responses: JSON-identical to the files that were uploaded
    assertThat(json(down, "match-cache/search/brave/aaaa.json"))
        .isEqualTo(json(data, "match-cache/search/brave/aaaa.json"));
    // the decoys never travel
    assertThat(actual).noneMatch(f -> f.startsWith("res/") || f.startsWith("logs/"));
  }

  @Test
  void downloadedBundleUploadsBackToTheSameDatabase() throws Exception {
    Path data = tmp.resolve("data");
    Files.createDirectories(data);
    Fixtures.write(data);
    DataExporter.exportAll(data, ds);
    Map<String, Long> first = DataSummary.counts(ds);

    byte[] zip = download();
    Path down = bundleToDir(zip, "downloaded");
    var report = DataExporter.exportAll(down, ds);
    assertThat(DataSummary.counts(ds)).isEqualTo(first);
    assertThat(DataExporter.verify(down, ds).mismatches()).isEmpty();
    assertThat(report.rows()).containsEntry("search_response", 2L);

    // and a second download is entry-for-entry the same bundle
    Path again = bundleToDir(download(), "again");
    assertThat(DataBundle.listFiles(again)).isEqualTo(DataBundle.listFiles(down));
    for (String f : DataBundle.listFiles(down)) {
      assertThat(Files.readString(again.resolve(f)))
          .as(f)
          .isEqualTo(Files.readString(down.resolve(f)));
    }
  }

  @Test
  void emptyDatabaseGivesAnEmptyBundle() throws Exception {
    DataExporter.migrate(ds);
    byte[] zip = download();
    assertThat(zip.length).isLessThan(100);
    assertThat(DataSummary.counts(ds).values()).containsOnly(0L);
  }

  private static JsonNode json(Path root, String rel) {
    return DataFiles.MAPPER.readTree(DataFiles.readText(root.resolve(rel)));
  }

  /** Lines of a jsonl by ico (the order is not preserved), as JSON. */
  private static Map<String, JsonNode> jsonLines(Path root, String rel) throws Exception {
    var out = new TreeMap<String, JsonNode>();
    List<String> lines = Files.readAllLines(root.resolve(rel));
    for (String l : lines) {
      if (l.isBlank()) {
        continue;
      }
      JsonNode n = DataFiles.MAPPER.readTree(l);
      String ico = DataFiles.str(DataFiles.resultOf(n), "ico");
      out.put(ico == null ? l : ico, n);
    }
    return out;
  }
}
