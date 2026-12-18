package cz.jobsearcher.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardLocation;
import cz.jobsearcher.boards.BoardReadResult;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Board ads end to end through the loader. Fictional data only. */
@Testcontainers
class BoardLoadTest {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final String ZORBEX = "00000001";

  DataSource ds;
  JobModelLoader loader;
  CrawlRunLog log;
  final List<Map<String, String>> resolved = new ArrayList<>();

  @BeforeEach
  void setUp() throws Exception {
    var d = new PGSimpleDataSource();
    d.setUrl(PG.getJdbcUrl());
    d.setUser(PG.getUsername());
    d.setPassword(PG.getPassword());
    ds = d;
    sql("drop schema public cascade; create schema public");
    JobModelLoader.migrate(ds);
    sql(
        "insert into company (ico, name, natural_person, min_employees, origin) values ('"
            + ZORBEX
            + "','Zorbex Stroje s.r.o.',false,10,'area_list')");
    var area = new Area(Set.of("900001"), Map.of("900001", "Testov"));
    resolved.clear();
    loader =
        new JobModelLoader(ds, area, LanguageMatch.of("volapük", ""))
            .scoreAfterLoad(false)
            .employerResolver((unknown, stats) -> {
              resolved.add(Map.copyOf(unknown));
              try (Connection c = ds.getConnection();
                  Statement st = c.createStatement()) {
                for (String ico : unknown.keySet()) {
                  st.executeUpdate(
                      "insert into company (ico, name, natural_person, min_employees, origin,"
                          + " needs_enrichment) values ('"
                          + ico
                          + "','placeholder',false,0,'job_ad_employer',true)");
                }
              } catch (SQLException e) {
                throw new IllegalStateException(e);
              }
            });
    log = new CrawlRunLog(ds, "jenprace");
  }

  // ---------------------------------------------------------------- helpers

  static BoardAd ad(String id, String title, String employer, String ico, String locality) {
    ObjectNode raw = JSON.createObjectNode();
    raw.put("note", "call +420 123 456 789 or a@b.cz");
    return new BoardAd(
        id,
        "https://jobs.example.test/ad/" + id,
        title,
        employer,
        ico,
        "Welcome. Contact: x@y.cz or +420 111 222 333. We speak volapük.",
        List.of(new BoardLocation(locality, "70000", "Ozubená 12")),
        new BigDecimal("30000"),
        new BigDecimal("40000"),
        "month",
        List.of("plný úvazek"),
        LocalDate.of(2026, 12, 1),
        null,
        raw);
  }

  BoardReadResult result(boolean complete, List<BoardAd> ads, Set<String> seen, Set<String> gone) {
    return new BoardReadResult(ads, seen, gone, complete, 1, ads.size(), List.of());
  }

  /** One run like ImportService's: start, load, finish with the complete flag. */
  long run(String source, BoardReadResult r) throws Exception {
    var l = new CrawlRunLog(ds, source);
    long id = l.start("test");
    var stats = loader.loadBoard(source, r, id);
    l.finishBoard(id, "ok", null, 3, r.completeSweep() && !r.seenIds().isEmpty(), stats);
    return id;
  }

  // ---------------------------------------------------------------- tests

  @Test
  void anAdsOwnIcoIsUsed_andAnUnknownIcoGoesThroughTheResolver() throws Exception {
    run(
        "jenprace",
        result(
            true,
            List.of(
                ad("a1", "Welder", "Whatever", ZORBEX, "Testov - Střed"),
                ad("a2", "Fitter", "New Firm", "00000099", "Testov")),
            Set.of("a1", "a2"),
            Set.of()));
    assertThat(
            scalar(
                "select merge_key from job_ad a join job j on j.id = a.job_id"
                    + " where a.source_ad_id = 'a1'"))
        .isEqualTo(ZORBEX + "|welder|900001");
    assertThat(scalar("select employer_ico from job_ad where source_ad_id = 'a2'"))
        .isEqualTo("00000099");
    assertThat(resolved).containsExactly(Map.of("00000099", "New Firm"));
  }

  @Test
  void aNameWithoutIcoMatchesTheUniqueCompany_soBoardAndOtherSourceMerge() throws Exception {
    run(
        "jenprace",
        result(
            true,
            List.of(ad("a1", "Welder", "ZORBEX STROJE, spol. s r.o.", null, "Testov")),
            Set.of("a1"),
            Set.of()));
    run(
        "easyprace",
        result(
            true,
            List.of(ad("b1", "Welder (m/f)", "Zorbex Stroje", null, "Testov - Část")),
            Set.of("b1"),
            Set.of()));
    assertThat(count("select count(*) from job")).isEqualTo(1);
    assertThat(scalar("select employer_ico from job")).isEqualTo(ZORBEX);
    assertThat(count("select count(*) from job_ad")).isEqualTo(2);
    assertThat(resolved).allMatch(Map::isEmpty);
  }

  @Test
  void anUnmatchedNameKeepsTheIcoNull_andMergesByNormalisedName() throws Exception {
    run(
        "jenprace",
        result(
            true,
            List.of(
                ad("a1", "Packer", "Nobody Ltd s.r.o.", null, "Testov"),
                ad("a2", "Packer", "NOBODY LTD", null, "Testov"),
                ad("a3", "Packer", "Other Firm s.r.o.", null, "Testov")),
            Set.of("a1", "a2", "a3"),
            Set.of()));
    assertThat(count("select count(*) from job_ad where employer_ico is null")).isEqualTo(3);
    assertThat(count("select count(*) from job")).isEqualTo(2);
    assertThat(scalar("select string_agg(merge_key, ',' order by merge_key) from job"))
        .isEqualTo("n:nobody ltd|packer|900001,n:other firm|packer|900001");
  }

  @Test
  void theRowCarriesTheMappedFields_withoutContacts() throws Exception {
    run(
        "jenprace",
        result(
            true,
            List.of(ad("a1", "Welder", "Whatever", null, "Testov - Střed")),
            Set.of("a1"),
            Set.of()));
    assertThat(
            scalar(
                "select location_kind || '|' || coalesce(cz_isco, '-') || '|' || wage_from"
                    + " || '|' || wage_unit || '|' || mentions_language || '|' || url from job_ad"))
        .isEqualTo("address|-|30000.00|month|true|https://jobs.example.test/ad/a1");
    assertThat(scalar("select description from job_ad")).doesNotContain("@").doesNotContain("111");
    assertThat(scalar("select raw::text from job_ad"))
        .doesNotContain("@")
        .doesNotContain("123 456");
    assertThat(
            scalar(
                "select municipality_code || '|' || in_area || '|' || address_text || '|' ||"
                    + " postal_code from job_ad_location"))
        .isEqualTo("900001|true|Ozubená 12|70000");
  }

  @Test
  void anOutOfAreaWorkplaceIsStoredWithoutMunicipality() throws Exception {
    run(
        "jenprace",
        result(
            true,
            List.of(ad("a1", "Welder", "Whatever", null, "Celá ČR")),
            Set.of("a1"),
            Set.of()));
    assertThat(
            scalar(
                "select coalesce(municipality_code, '-') || '|' || in_area || '|' ||"
                    + " address_text from job_ad_location"))
        .isEqualTo("-|false|Ozubená 12, Celá ČR");
  }

  @Test
  void goneIdsCloseAtOnce_andAnAdIsClosedOnlyAfterTwoCompleteSweepsMissedInARow() throws Exception {
    var ads =
        List.of(
            ad("a", "Job A", "Firm A", null, "Testov"),
            ad("b", "Job B", "Firm B", null, "Testov"),
            ad("c", "Job C", "Firm C", null, "Testov"),
            ad("d", "Job D", "Firm D", null, "Testov"));
    run("jenprace", result(true, ads, Set.of("a", "b", "c", "d"), Set.of()));
    assertThat(open()).containsExactlyInAnyOrder("a", "b", "c", "d");

    // sweep 2: c and d missing once; d is gone for good
    run("jenprace", result(true, List.of(), Set.of("a", "b"), Set.of("d")));
    assertThat(open()).containsExactlyInAnyOrder("a", "b", "c");

    // an incomplete run closes nothing
    run("jenprace", result(false, List.of(), Set.of("a"), Set.of()));
    assertThat(open()).containsExactlyInAnyOrder("a", "b", "c");

    // a complete run that saw nothing is not a sweep
    run("jenprace", result(true, List.of(), Set.of(), Set.of()));
    assertThat(open()).containsExactlyInAnyOrder("a", "b", "c");

    // sweep 3 (previous complete sweep: 2): c missed 2 and 3 -> closed; b was seen in 2 -> open
    run("jenprace", result(true, List.of(), Set.of("a"), Set.of()));
    assertThat(open()).containsExactlyInAnyOrder("a", "b");
    assertThat(scalar("select status from job where merge_key like 'n:firm c|%'"))
        .isEqualTo("closed");
    assertThat(scalar("select status from job where merge_key like 'n:firm a|%'"))
        .isEqualTo("open");

    // a closed ad that comes back is open again
    run("jenprace", result(false, List.of(), Set.of("c"), Set.of()));
    assertThat(open()).containsExactlyInAnyOrder("a", "b", "c");
  }

  @Test
  void theFirstCompleteSweepClosesNothing() throws Exception {
    run(
        "jenprace",
        result(false, List.of(ad("a", "Job A", "Firm A", null, "Testov")), Set.of("a"), Set.of()));
    run("jenprace", result(true, List.of(), Set.of("zzz"), Set.of()));
    assertThat(open()).containsExactly("a");
  }

  @Test
  void aSecondLoadOfTheSameAdsChangesNothing_andOtherSourcesAreUntouched() throws Exception {
    var ads = List.of(ad("a", "Job A", "Firm A", null, "Testov"));
    run("jenprace", result(true, ads, Set.of("a"), Set.of()));
    run(
        "easyprace",
        result(true, List.of(ad("e", "Job E", "Firm E", null, "Testov")), Set.of("e"), Set.of()));
    var stats = loader.loadBoard("jenprace", result(true, ads, Set.of("a"), Set.of()), lastRun());
    assertThat(stats.adsNew).isZero();
    assertThat(stats.adsChanged).isZero();
    run("jenprace", result(true, List.of(), Set.of("a"), Set.of()));
    run("jenprace", result(true, List.of(), Set.of("a"), Set.of()));
    assertThat(count("select count(*) from job_ad where closed_at is null")).isEqualTo(2);
  }

  // ---------------------------------------------------------------- sql

  long lastRun() throws SQLException {
    return count("select max(id) from crawl_run");
  }

  List<String> open() throws SQLException {
    var out = new ArrayList<String>();
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "select source_ad_id from job_ad where closed_at is null"
                    + " and source_code = 'jenprace'")) {
      while (rs.next()) {
        out.add(rs.getString(1));
      }
    }
    return out;
  }

  void sql(String s) throws SQLException {
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement()) {
      st.execute(s);
    }
  }

  String scalar(String s) throws SQLException {
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(s)) {
      return rs.next() ? rs.getString(1) : null;
    }
  }

  long count(String s) throws SQLException {
    return Long.parseLong(scalar(s));
  }
}
