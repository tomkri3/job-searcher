package cz.jobsearcher.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

/** The fresh validation sample, the second search cache, phase2 searches and job sources. */
@Testcontainers
class ExtraDataSetsTest {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  @TempDir Path tmp;
  Path data;
  DataSource ds;

  @BeforeEach
  void setUp() throws Exception {
    var d = new PGSimpleDataSource();
    d.setUrl(PG.getJdbcUrl());
    d.setUser(PG.getUsername());
    d.setPassword(PG.getPassword());
    d.setReWriteBatchedInserts(true);
    ds = d;
    sql("drop schema public cascade; create schema public");
    data = tmp.resolve("data");
    Files.createDirectories(data);
    Fixtures.write(data);
    Fixtures.writeExtra(data);
  }

  // ---------------------------------------------------------------- fresh validation set

  @Test
  void freshSetIsKeptApartFromTheOriginalSample() throws Exception {
    var report = DataExporter.exportAll(data, ds);
    assertThat(report.rows())
        .containsEntry("sample_company", 5L) // 2 original + 3 fresh
        .containsEntry("ground_truth", 5L) // 2 original + 2 fresh via truth files + 1 in sample.csv
        .containsEntry("validation_report", 4L)
        .containsEntry("match_run", 7L);
    assertThat(DataExporter.verify(data, ds).mismatches()).isEmpty();

    // the same ICO lives in both sets
    assertThat(scalar("select count(*) from sample_company where ico='00000001'")).isEqualTo("2");
    assertThat(
            scalar("select band from sample_company where sample_set='fresh' and ico='00000001'"))
        .isEqualTo("20 - 24");
    assertThat(
            scalar(
                "select band from sample_company where sample_set='original' and ico='00000001'"))
        .isEqualTo("20 - 24");
    assertThat(scalar("select count(*) from sample_company where sample_set='original'"))
        .isEqualTo("2");
    assertThat(
            scalar(
                "select truth_status from ground_truth where sample_set='fresh' and ico='00067890'"))
        .isEqualTo("none");
    assertThat(
            scalar(
                "select source_file from ground_truth where sample_set='fresh' and"
                    + " ico='00012345'"))
        .isEqualTo("fresh/sample.csv");
    // original labels are untouched
    assertThat(
            scalar(
                "select true_website from ground_truth where sample_set='original' and"
                    + " ico='00000001'"))
        .isEqualTo("https://acme.example");
  }

  @Test
  void severalSitesInTrueWebsiteAreStoredAsWritten() throws Exception {
    DataExporter.exportAll(data, ds);
    assertThat(
            scalar(
                "select true_website from ground_truth where sample_set='fresh' and"
                    + " ico='00000001'"))
        .isEqualTo("https://acme.example | https://acme-shop.example.cz");
  }

  @Test
  void runNamesDoNotCollide() throws Exception {
    DataExporter.exportAll(data, ds);
    assertThat(
            scalar(
                "select string_agg(label, ',' order by label) from match_run where label like"
                    + " 'fresh/%' or label = 'v4-free'"))
        .isEqualTo("fresh/chrome,fresh/v4-free,v4-free");
    assertThat(scalar("select count(*) from website_match where run_label='fresh/chrome'"))
        .isEqualTo("2");
    assertThat(scalar("select status from website_match where run_label='v4-free'"))
        .isEqualTo("CONFIRMED");
    assertThat(scalar("select status from website_match where run_label='fresh/v4-free'"))
        .isEqualTo("UNVERIFIED");
    assertThat(scalar("select count(*) from match_candidate where run_label like 'fresh/%'"))
        .isEqualTo("3");
    assertThat(scalar("select markdown from validation_report where label='v4-free'"))
        .startsWith("# Original");
    assertThat(scalar("select markdown from validation_report where label='fresh/v4-free'"))
        .startsWith("# Fresh free");
  }

  // ---------------------------------------------------------------- second search cache

  @Test
  void secondSearchCacheHasItsOwnCacheSetAndResults() throws Exception {
    DataExporter.exportAll(data, ds);
    assertThat(
            scalar(
                "select provider || ':' || ico || ':' || hit_count from search_response where"
                    + " cache_set='match-cache-chrome'"))
        .isEqualTo("seznam-chrome:00012345:2");
    assertThat(scalar("select kind from match_run where label='match-cache-chrome'"))
        .isEqualTo("latest-cache");
    assertThat(scalar("select count(*) from website_match where run_label='match-cache-chrome'"))
        .isEqualTo("1");
  }

  // ---------------------------------------------------------------- phase2 searches

  @Test
  void phase2SearchesUseTheMatcherCacheKey() throws Exception {
    DataExporter.exportAll(data, ds);
    // folded: diacritics stripped, lower case, nbsp and runs of spaces become one space
    String expected = sha256("zorbex nabidky prace");
    assertThat(
            scalar(
                "select query_hash from search_response where cache_set='phase2-aggregator-search'"
                    + " and source_file='01'"))
        .isEqualTo(expected);
    assertThat(
            scalar(
                "select provider || '|' || normalised_query || '|' || hit_count || '|' ||"
                    + " coalesce(ico,'-') from search_response where"
                    + " cache_set='phase2-aggregator-search' and source_file='01'"))
        .isEqualTo("brave|zorbex nabidky prace|2|-");
    assertThat(
            scalar(
                "select raw->'response'->'web'->'results'->1->>'url' from search_response where"
                    + " source_file='01'"))
        .isEqualTo("https://work.example.cz");
    assertThat(scalar("select count(*) from search_response where source_file is not null"))
        .isEqualTo("2");
    assertThat(DataExporter.verify(data, ds).ok()).isTrue();
  }

  @Test
  void aNulEscapeInASearchSnippetIsReplacedBecauseJsonbCannotStoreIt() throws Exception {
    DataExporter.exportAll(data, ds);
    // file 02 has "bin\u0000ary" (a NUL) and "\\u0000" (a backslash and the text u0000)
    assertThat(
            scalar(
                "select raw->'response'->'web'->'results'->0->'extra_snippets'->>0 from"
                    + " search_response where source_file='02'"))
        .isEqualTo("bin�ary\\u0000");
    assertThat(DataExporter.verify(data, ds).mismatches()).isEmpty();
  }

  // ---------------------------------------------------------------- job sources

  @Test
  void jobSourcesAreAllTextKeyedByHost() throws Exception {
    var report = DataExporter.exportAll(data, ds);
    assertThat(report.rows()).containsEntry("job_source", 2L);
    assertThat(
            scalar(
                "select region_ad_count || '|' || terms_quote || '|' || notes from job_source"
                    + " where host='jobs.example.cz'"))
        .isEqualTo("1923 Zorbex Town (3675 region)|quote, with comma|two\nlines");
    // blank cells are null; the BOM did not end up in the first column name
    assertThat(
            scalar(
                "select (type is not null and found_via is null)::text from job_source"
                    + " where host='work.example.cz'"))
        .isEqualTo("true");
    assertThat(scalar("select count(*) from job_source where found_via is null")).isEqualTo("1");
    assertThat(
            scalar(
                "select count(*) from information_schema.columns where table_name='job_source'"
                    + " and data_type <> 'text' and column_name <> 'loaded_at'"))
        .isEqualTo("0");
  }

  @Test
  void verifyNoticesAChangedJobSource() throws Exception {
    DataExporter.exportAll(data, ds);
    sql("update job_source set active='no' where host='jobs.example.cz'");
    var v = DataExporter.verify(data, ds);
    assertThat(v.ok()).isFalse();
    assertThat(v.mismatches()).anySatisfy(m -> assertThat(m).contains("jobs.example.cz", "active"));
  }

  // ---------------------------------------------------------------- idempotence, migration

  @Test
  void exportingTwiceChangesNothing() throws Exception {
    DataExporter.exportAll(data, ds);
    var before = DataSummary.counts(ds);
    String snapshot = snapshot();
    var again = DataExporter.exportAll(data, ds);
    assertThat(DataSummary.counts(ds)).isEqualTo(before);
    assertThat(snapshot()).isEqualTo(snapshot);
    assertThat(again.rows()).containsEntry("job_source", 2L).containsEntry("sample_company", 5L);
    assertThat(DataExporter.verify(data, ds).ok()).isTrue();
  }

  @Test
  void v2KeepsRowsLoadedUnderV1() throws Exception {
    Flyway.configure()
        .dataSource(ds)
        .locations("classpath:db/migration")
        .target("1")
        .load()
        .migrate();
    sql(
        "insert into sample_company (ico, res_name) values ('00000001', 'Old row');"
            + "insert into ground_truth (ico, truth_status, source_file) values ('00000001',"
            + " 'found', 'truth-part1.csv')");
    DataExporter.migrate(ds);
    assertThat(scalar("select sample_set from sample_company where ico='00000001'"))
        .isEqualTo("original");
    assertThat(scalar("select sample_set from ground_truth where ico='00000001'"))
        .isEqualTo("original");
  }

  // ---------------------------------------------------------------- bundle and download

  @Test
  void bundleCarriesExactlyTheNewFiles() throws Exception {
    var bos = new ByteArrayOutputStream();
    DataBundle.write(data, bos);
    Path out = tmp.resolve("out");
    Files.createDirectories(out);
    DataBundle.extract(new ByteArrayInputStream(bos.toByteArray()), out, DataBundle.Limits.DEFAULT);
    assertThat(DataBundle.listFiles(out))
        .contains(
            "validation/fresh/sample.csv",
            "validation/fresh/truth-part1.csv",
            "validation/fresh/truth-part2.csv",
            "validation/fresh/chrome/results.jsonl",
            "validation/fresh/chrome/run.json",
            "validation/fresh/v4-free/results.jsonl",
            "validation/fresh/v4-free/run.json",
            "validation/fresh/report-chrome.md",
            "validation/fresh/report-v4-free.md",
            "match-cache-chrome/search/seznam-chrome/dddd.json",
            "match-cache-chrome/results/00012345.json",
            "phase2/aggregator-search/01.json",
            "phase2/aggregator-search/02.json",
            "phase2/job-sources.csv")
        .doesNotContain(
            "validation/fresh/chrome/results.csv",
            "validation/fresh/labeller-original-part1.csv",
            "validation/fresh/sample-for-labelling.csv",
            "phase2/job-sources.md",
            "phase2/aggregator-search/notes.txt");
    assertThat(DataBundle.listFiles(out)).hasSize(13 + 14 + 2 /* v4-free run + report */);
  }

  @Test
  void isAllowedPathAcceptsTheNewLayoutOnly() {
    for (String ok :
        new String[] {
          "validation/fresh/sample.csv",
          "validation/fresh/truth-part1.csv",
          "validation/fresh/report-chrome.md",
          "validation/fresh/chrome/results.jsonl",
          "validation/fresh/v4-free/run.json",
          "match-cache-chrome/search/seznam-chrome/0225d6.json",
          "phase2/aggregator-search/01.json",
          "phase2/job-sources.csv"
        }) {
      assertThat(DataBundle.isAllowedPath(ok)).as(ok).isTrue();
    }
    for (String bad :
        new String[] {
          "validation/fresh/results.csv",
          "validation/fresh/chrome/results.csv",
          "validation/fresh/labeller-original-part1.csv",
          "validation/fresh/sample-for-labelling.csv",
          "validation/fresh/a/b/results.jsonl",
          "phase2/job-sources.md",
          "phase2/aggregator-search/notes.txt",
          "phase2/aggregator-search/a/01.json",
          "phase2/other.csv",
          "phase2/../.env",
          "data/mpsv/x.json",
          "config/poc.properties"
        }) {
      assertThat(DataBundle.isAllowedPath(bad)).as(bad).isFalse();
    }
  }

  @Test
  void downloadWritesTheNewSetsBackToTheirPaths() throws Exception {
    DataExporter.exportAll(data, ds);
    var bos = new ByteArrayOutputStream();
    BundleWriter.write(ds, bos);
    Path down = tmp.resolve("down");
    Files.createDirectories(down);
    DataBundle.extract(
        new ByteArrayInputStream(bos.toByteArray()), down, DataBundle.Limits.DEFAULT);

    var files = DataBundle.listFiles(down);
    assertThat(files)
        .contains(
            "validation/fresh/sample.csv",
            "validation/fresh/truth-part1.csv",
            "validation/fresh/truth-part2.csv",
            "validation/fresh/chrome/results.jsonl",
            "validation/fresh/chrome/run.json",
            "validation/fresh/v4-free/results.jsonl",
            "validation/fresh/report-chrome.md",
            "validation/fresh/report-v4-free.md",
            "validation/report-v4-free.md",
            "match-cache-chrome/search/seznam-chrome/dddd.json",
            "match-cache-chrome/results/00012345.json",
            "phase2/aggregator-search/01.json",
            "phase2/aggregator-search/02.json",
            "phase2/job-sources.csv");
    // nothing was invented under another name
    assertThat(files).noneMatch(f -> f.contains("phase2-aggregator-search"));

    // phase2 searches come back JSON-identical, under their own file numbers
    for (String n : new String[] {"01", "02"}) {
      String rel = "phase2/aggregator-search/" + n + ".json";
      // (the NUL escape of file 02 came back as U+FFFD, the one lossy step)
      assertThat(json(down, rel))
          .as(rel)
          .isEqualTo(
              DataFiles.MAPPER.readTree(
                  DataFiles.jsonbSafe(DataFiles.readText(data.resolve(rel)))));
    }
    // the catalogue: same rows, header and values (sorted by host; the BOM is not recreated)
    assertThat(Csv.read(down.resolve("phase2/job-sources.csv")))
        .containsExactlyInAnyOrderElementsOf(Csv.read(data.resolve("phase2/job-sources.csv")));
    assertThat(Files.readString(down.resolve("phase2/job-sources.csv")))
        .startsWith(Fixtures.JOB_SOURCES_HEADER);
    // fresh sample: rows plus the label that sits in the sample file
    assertThat(Csv.read(down.resolve("validation/fresh/sample.csv")))
        .containsExactlyInAnyOrderElementsOf(Csv.read(data.resolve("validation/fresh/sample.csv")));
    // truth: same effective rows in both sets, multi-site value intact
    assertThat(DataExporter.truthRows(down)).isEqualTo(DataExporter.truthRows(data));
    assertThat(Files.readString(down.resolve("validation/fresh/truth-part1.csv")))
        .contains("https://acme.example | https://acme-shop.example.cz");
    assertThat(Files.readString(down.resolve("validation/fresh/report-chrome.md")))
        .isEqualTo("# Fresh chrome report\n");

    // and the downloaded files load back into the same database, unchanged
    var before = DataSummary.counts(ds);
    String snapshot = snapshot();
    DataExporter.exportAll(down, ds);
    assertThat(DataSummary.counts(ds)).isEqualTo(before);
    assertThat(snapshot()).isEqualTo(snapshot);
    assertThat(DataExporter.verify(down, ds).mismatches()).isEmpty();
  }

  // ---------------------------------------------------------------- helpers

  /** Content of the new tables (not loaded_at), as one text. */
  private String snapshot() throws SQLException {
    return scalar(
        "select (select coalesce(string_agg(t::text, ';' order by sample_set, ico), '') from"
            + " (select sample_set, ico, res_name, band, address from sample_company) t)"
            + " || (select coalesce(string_agg(t::text, ';' order by sample_set, ico), '') from"
            + " (select sample_set, ico, true_website, truth_status, source_file from"
            + " ground_truth) t) || (select coalesce(string_agg(t::text, ';' order by host), '')"
            + " from (select host, type, region_ad_count, terms_quote, notes, active from"
            + " job_source) t) || (select coalesce(string_agg(t::text, ';' order by cache_set,"
            + " query_hash), '') from (select cache_set, query_hash, source_file, hit_count,"
            + " raw::text from search_response) t) || (select coalesce(string_agg(t::text, ';'"
            + " order by label), '') from (select label, markdown from validation_report) t)");
  }

  private static String sha256(String s) throws Exception {
    return HexFormat.of()
        .formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
  }

  private static JsonNode json(Path root, String rel) {
    return DataFiles.MAPPER.readTree(DataFiles.readText(root.resolve(rel)));
  }

  private void sql(String s) throws SQLException {
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement()) {
      st.execute(s);
    }
  }

  private String scalar(String s) throws SQLException {
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(s)) {
      rs.next();
      return rs.getString(1);
    }
  }
}
