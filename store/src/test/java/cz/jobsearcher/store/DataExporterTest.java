package cz.jobsearcher.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Runs against the same PostGIS image family as docker-compose.yml. */
@Testcontainers
class DataExporterTest {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  @TempDir Path data;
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
    Fixtures.write(data);
  }

  @Test
  void exportsEverythingAndVerifies() throws Exception {
    var report = DataExporter.exportAll(data, ds);
    assertThat(report.rows())
        .containsEntry("company", 2L)
        .containsEntry("ares_subject", 2L)
        .containsEntry("match_run", 3L)
        .containsEntry("website_match", 4L)
        .containsEntry("match_candidate", 2L)
        .containsEntry("search_response", 2L)
        .containsEntry("sample_company", 2L)
        .containsEntry("ground_truth", 2L)
        .containsEntry("validation_report", 1L);

    var v = DataExporter.verify(data, ds);
    assertThat(v.mismatches()).isEmpty();
    assertThat(v.ok()).isTrue();

    assertThat(scalar("select ico from search_response where cache_set='match-cache'"))
        .isEqualTo("00000001");
    assertThat(
            scalar("select (raw->'hits'->0->>'title') from search_response where ico='00000001'"))
        .isEqualTo("Acme Žluťoučký");
    assertThat(scalar("select not_found::text from ares_subject where ico='00000002'"))
        .isEqualTo("true");
    // truth: first labelled row wins (part1 labels 00000001 found; part2 repeats it as none)
    assertThat(scalar("select true_website from ground_truth where ico='00000001'"))
        .isEqualTo("https://acme.example");
    assertThat(scalar("select truth_status from ground_truth where ico='00000002'"))
        .isEqualTo("unsure");
  }

  @Test
  void toleratesOldResultFormats() throws Exception {
    DataExporter.exportAll(data, ds);
    // v1 lines have no matcherVersion, evidenceType, sourceName
    assertThat(
            scalar(
                "select (matcher_version is null and evidence_type is null and source_name is null)"
                    + "::text from website_match where run_label='v1' and ico='00000001'"))
        .isEqualTo("true");
    assertThat(
            scalar(
                "select matcher_version::text from website_match where run_label='v2' and ico='00000001'"))
        .isEqualTo("3");
    // the unknown field and null candidates of the cache file are tolerated and kept in raw
    assertThat(
            scalar(
                "select raw->>'someFutureField' from website_match where run_label='match-cache'"))
        .isEqualTo("7");
  }

  @Test
  void exportTwiceIsIdempotent() throws Exception {
    DataExporter.exportAll(data, ds);
    long before = total();
    DataExporter.exportAll(data, ds);
    assertThat(total()).isEqualTo(before);
    assertThat(DataExporter.verify(data, ds).ok()).isTrue();
  }

  @Test
  void shrinkingCandidateListRemovesStaleRows() throws Exception {
    DataExporter.exportAll(data, ds);
    Files.writeString(
        data.resolve("validation/v2/results.jsonl"),
        "{\"result\":{\"ico\":\"00000001\",\"candidates\":[]},\"elapsedMs\":1}\n");
    DataExporter.exportAll(data, ds);
    assertThat(scalar("select count(*) from match_candidate where run_label='v2'")).isEqualTo("0");
  }

  @Test
  void verifyReportsMissingAndChangedSearchFiles() throws Exception {
    DataExporter.exportAll(data, ds);
    Path dir = data.resolve("match-cache/search/brave");
    Files.writeString(
        dir.resolve("bbbb.json"), "{\"provider\":\"brave\",\"query\":\"new\",\"hits\":[]}");
    Files.writeString(
        dir.resolve("aaaa.json"),
        "{\"provider\":\"brave\",\"query\":\"00000001 acme\",\"hits\":[]}");
    var v = DataExporter.verify(data, ds);
    assertThat(v.ok()).isFalse();
    assertThat(v.mismatches())
        .anySatisfy(m -> assertThat(m).contains("bbbb").contains("not in db"))
        .anySatisfy(m -> assertThat(m).contains("aaaa").contains("differs"))
        .anySatisfy(m -> assertThat(m).contains("count search_response"));
  }

  @Test
  void migrationsCreateTables() throws Exception {
    DataExporter.migrate(ds);
    assertThat(
            scalar(
                "select count(*) from information_schema.tables where table_schema='public' and"
                    + " table_name in ('company','ares_subject','match_run','website_match',"
                    + "'match_candidate','search_response','sample_company','ground_truth',"
                    + "'validation_report')"))
        .isEqualTo("9");
  }

  // ---------------------------------------------------------------- helpers

  private long total() throws SQLException {
    return Long.parseLong(
        scalar(
            "select (select count(*) from company) + (select count(*) from ares_subject)"
                + " + (select count(*) from match_run) + (select count(*) from website_match)"
                + " + (select count(*) from match_candidate) + (select count(*) from"
                + " search_response) + (select count(*) from sample_company) + (select count(*)"
                + " from ground_truth) + (select count(*) from validation_report)"));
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
