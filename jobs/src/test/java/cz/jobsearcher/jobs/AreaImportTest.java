package cz.jobsearcher.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import cz.jobsearcher.companies.AresClient;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The area scope, the area from the database and the ARES employer resolver, against a local ARES
 * stub. Fictional data only: town 999999 "Testov", employers such as "Zorbex s.r.o.".
 */
@Testcontainers
class AreaImportTest {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  static final String IN = "999999";
  static final String OUT = "999888";
  static final Instant MODIFIED = Instant.parse("2026-12-17T22:09:32Z");

  @TempDir Path dir;
  DataSource ds;
  Path mpsv;
  HttpServer ares;
  String aresBase;

  /** IČO to HTTP status the stub answers (default 200). */
  final Map<String, Integer> status = new ConcurrentHashMap<>();

  final List<String> aresPaths = new CopyOnWriteArrayList<>();
  final List<Long> aresTimes = new CopyOnWriteArrayList<>();

  @BeforeEach
  void setUp() throws Exception {
    var d = new PGSimpleDataSource();
    d.setUrl(PG.getJdbcUrl());
    d.setUser(PG.getUsername());
    d.setPassword(PG.getPassword());
    ds = d;
    sql("drop schema public cascade; create schema public");
    JobModelLoader.migrate(ds);
    mpsv = dir.resolve("volna-mista.json");
    status.clear();
    ares = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    ares.createContext(
        "/ares/",
        ex -> {
          String ico = ex.getRequestURI().getPath().substring("/ares/".length());
          aresPaths.add(ico);
          aresTimes.add(System.nanoTime());
          int code = status.getOrDefault(ico, 200);
          byte[] body = code == 200 ? aresJson(ico).getBytes(StandardCharsets.UTF_8) : new byte[0];
          ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
          if (body.length > 0) {
            ex.getResponseBody().write(body);
          }
          ex.close();
        });
    ares.start();
    aresBase = "http://127.0.0.1:" + ares.getAddress().getPort() + "/ares/";
  }

  @AfterEach
  void stop() {
    ares.stop(0);
  }

  static String aresJson(String ico) {
    return "{\"ico\":\""
        + ico
        + "\",\"obchodniJmeno\":\"Official "
        + ico
        + " s.r.o.\",\"sidlo\":{\"kodKraje\":90,\"kodOkresu\":9001,\"kodObce\":999999,"
        + "\"nazevObce\":\"Testov\",\"psc\":12345,\"textovaAdresa\":\"Testovací 1, Testov\","
        + "\"kodAdresnihoMista\":777},\"pravniForma\":\"112\","
        + "\"seznamRegistraci\":{\"stavZdrojeRes\":\"AKTIVNI\"}}";
  }

  // ---------------------------------------------------------------- builders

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

  void write(String... ads) throws IOException {
    Files.writeString(mpsv, "{\"polozky\":[" + String.join(",", ads) + "]}");
  }

  JobModelLoader areaLoader(EmployerResolver resolver) {
    return new JobModelLoader(
            ds,
            new Area(Set.of(IN), Map.of(IN, "Testov")),
            LanguageMatch.off(),
            ScoringConfig.empty())
        .scope(JobModelLoader.Scope.AREA)
        .employerResolver(resolver);
  }

  AresEmployerResolver ares(int cap, Clock clock) {
    return new AresEmployerResolver(
        ds,
        new AresClient(aresBase, null, Duration.ofMillis(200), 1, Duration.ofMillis(1)),
        cap,
        AresEmployerResolver.DEFAULT_RECHECK,
        clock);
  }

  AresEmployerResolver ares(int cap) {
    return ares(cap, Clock.systemUTC());
  }

  void areaCompany(String ico, String name, String code, String town) throws SQLException {
    sql(
        "insert into company (ico, name, natural_person, min_employees, municipality_code,"
            + " municipality_name, origin) values ('"
            + ico
            + "','"
            + name
            + "',false,10,"
            + (code == null ? "null" : "'" + code + "'")
            + ","
            + (town == null ? "null" : "'" + town + "'")
            + ",'area_list')");
  }

  // ---------------------------------------------------------------- area scope

  @Test
  void areaScopeStoresOnlyAreaAds_closesFormerOnes_andIsIdempotent() throws Exception {
    areaCompany("00000001", "Zorbex s.r.o.", IN, "Testov");
    var a = ad(1, "Welder", "00000001", "Zorbex s.r.o.", IN);
    var b = ad(2, "Fitter", "00000001", "Zorbex s.r.o.", OUT);
    var c = ad(3, "Packer", "00000001", "Zorbex s.r.o.", IN);
    write(a, b, c);
    var loader = areaLoader(null);

    LoadStats first = loader.loadInto(mpsv, MODIFIED, null);
    assertThat(first.adsSeen).isEqualTo(3);
    assertThat(first.adsNew).isEqualTo(2);
    assertThat(first.adsOutOfScope).isEqualTo(1);
    assertThat(count("select count(*) from job_ad")).isEqualTo(2);
    assertThat(count("select count(*) from job_ad where source_ad_id = '2'")).isZero();
    assertThat(count("select count(*) from job_ad_location where not in_area")).isZero();

    LoadStats second = loader.loadInto(mpsv, MODIFIED, null);
    assertThat(second.adsNew).isZero();
    assertThat(second.adsChanged).isZero();
    assertThat(second.adsClosed).isZero();
    assertThat(second.adsUnchanged).isEqualTo(2);

    // ad 3 moves out of the area; ad 4 appears
    write(
        a,
        b,
        ad(3, "Packer", "00000001", "Zorbex s.r.o.", OUT),
        ad(4, "Cook", "00000001", "Zorbex s.r.o.", IN));
    LoadStats third = loader.loadInto(mpsv, MODIFIED, null);
    assertThat(third.adsNew).isEqualTo(1);
    assertThat(third.adsChanged).isZero();
    assertThat(third.adsClosed).isEqualTo(1);
    assertThat(scalar("select closed_at is not null from job_ad where source_ad_id = '3'"))
        .isEqualTo("t");
    assertThat(
            scalar(
                "select j.status from job j join job_ad a on a.job_id = j.id"
                    + " where a.source_ad_id = '3'"))
        .isEqualTo("closed");
    assertThat(count("select count(*) from job where status = 'open'")).isEqualTo(2);
  }

  @Test
  void anEmptyFileFailsTheRunInsteadOfClosingEverything() throws Exception {
    areaCompany("00000001", "Zorbex s.r.o.", IN, "Testov");
    write(ad(1, "Welder", "00000001", "Zorbex s.r.o.", IN));
    areaLoader(null).loadInto(mpsv, MODIFIED, null);
    write();
    var loader = areaLoader(null);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> loader.loadInto(mpsv, MODIFIED, null))
        .isInstanceOf(IllegalStateException.class);
    assertThat(count("select count(*) from job_ad where closed_at is null")).isEqualTo(1);
    assertThat(scalar("select status from crawl_run order by id desc limit 1")).isEqualTo("failed");
  }

  @Test
  void municipalityInAreaFlagFollowsTheConfiguredArea() throws Exception {
    areaCompany("00000001", "Zorbex s.r.o.", IN, "Testov");
    sql("insert into municipality (code, name, in_area) values ('999777', 'Oldtown', true)");
    write(ad(1, "Welder", "00000001", "Zorbex s.r.o.", IN));
    areaLoader(null).loadInto(mpsv, MODIFIED, null);
    assertThat(scalar("select in_area from municipality where code = '999777'")).isEqualTo("f");
    assertThat(scalar("select in_area from municipality where code = '" + IN + "'")).isEqualTo("t");
  }

  // ---------------------------------------------------------------- area from the database

  @Test
  void areaFromDatabaseUsesAreaListCodesAndTheConfiguredCodeForAmbiguousNames() throws Exception {
    areaCompany("00000001", "A", IN, "Testov");
    areaCompany("00000002", "B", IN, "Testov");
    areaCompany("00000003", "C", "999001", "Bigville");
    areaCompany("00000004", "D", "999002", "Bigville");
    areaCompany("00000005", "E", "999003", null);
    sql(
        "insert into company (ico, name, natural_person, min_employees, municipality_code,"
            + " municipality_name, origin) values ('00000006','F',false,1,'999555','Elsewhere',"
            + "'job_ad_employer')");
    Path props = dir.resolve("private.properties");
    Files.writeString(
        props,
        "area.municipalityCodes=999000\narea.municipalityCodeNames=999000:Bigville\n",
        StandardCharsets.UTF_8);

    Area area = Area.fromDatabase(ds, props);

    assertThat(area.municipalityCodes()).containsExactlyInAnyOrder(IN, "999000", "999003");
    assertThat(area.municipalityNames())
        .containsEntry(IN, "Testov")
        .containsEntry("999000", "Bigville");
    assertThat(area.contains("999001")).isFalse();
    assertThat(area.contains("999555")).isFalse();
  }

  // ---------------------------------------------------------------- ARES

  @Test
  void anAresHitInsertsTheEmployerWithItsData_andIsCached() throws Exception {
    write(ad(1, "Welder", "00000042", "Zorbex s.r.o.", IN));
    LoadStats st = areaLoader(ares(300)).loadInto(mpsv, MODIFIED, null);

    assertThat(st.adsNew).isEqualTo(1);
    assertThat(st.rejected).isEmpty();
    assertThat(st.aresLookups).isEqualTo(1);
    assertThat(st.aresRequests).isEqualTo(1);
    assertThat(st.employersAdded).isEqualTo(1);
    assertThat(
            scalar(
                "select origin || '|' || name || '|' || legal_form_code || '|' || natural_person"
                    + " || '|' || municipality_code || '|' || municipality_name || '|' ||"
                    + " postal_code || '|' || needs_enrichment from company where ico = '00000042'"))
        .isEqualTo("job_ad_employer|Official 00000042 s.r.o.|112|false|999999|Testov|12345|false");
    assertThat(scalar("select not_found from ares_subject where ico = '00000042'")).isEqualTo("f");

    // the company is known now: a second load makes no request
    aresPaths.clear();
    areaLoader(ares(300)).loadInto(mpsv, MODIFIED, null);
    assertThat(aresPaths).isEmpty();
  }

  @Test
  void aCachedAresSubjectIsUsedWithoutARequest() throws Exception {
    sql(
        "insert into ares_subject (ico, raw, not_found, fetched_at) values ('00000042', '"
            + aresJson("00000042")
            + "'::jsonb, false, now())");
    write(ad(1, "Welder", "00000042", "Zorbex s.r.o.", IN));
    LoadStats st = areaLoader(ares(300)).loadInto(mpsv, MODIFIED, null);
    assertThat(aresPaths).isEmpty();
    assertThat(st.aresLookups).isZero();
    assertThat(st.aresCacheHits).isEqualTo(1);
    assertThat(scalar("select name from company where ico = '00000042'"))
        .isEqualTo("Official 00000042 s.r.o.");
  }

  @Test
  void anAresMissLoadsTheAdWithAPlaceholder_andALaterRunEnrichesIt() throws Exception {
    status.put("00000043", 404);
    write(ad(1, "Welder", "00000043", "Quillon Works s.r.o.", IN));
    LoadStats st = areaLoader(ares(300)).loadInto(mpsv, MODIFIED, null);

    assertThat(st.adsNew).isEqualTo(1);
    assertThat(st.rejected).isEmpty();
    assertThat(st.employersPlaceholder).isEqualTo(1);
    assertThat(
            scalar(
                "select origin || '|' || name || '|' || natural_person || '|' || min_employees"
                    + " || '|' || coalesce(legal_form_code, '-') || '|' || needs_enrichment"
                    + " from company where ico = '00000043'"))
        .isEqualTo("job_ad_employer|Quillon Works s.r.o.|false|0|-|true");
    assertThat(scalar("select not_found from ares_subject where ico = '00000043'")).isEqualTo("t");
    String mergeKey = scalar("select merge_key from job");
    assertThat(mergeKey).startsWith("00000043|");

    // within 7 days the not-found entry is trusted: no request, the placeholder stays
    aresPaths.clear();
    LoadStats again = areaLoader(ares(300)).loadInto(mpsv, MODIFIED, null);
    assertThat(aresPaths).isEmpty();
    assertThat(again.aresLookups).isZero();
    assertThat(scalar("select needs_enrichment from company where ico = '00000043'"))
        .isEqualTo("t");

    // ARES now knows the company, and the entry is 8 days old: the next load looks it up and fills
    // the same row; the IČO and the job's merge key do not change
    status.remove("00000043");
    sql("update ares_subject set fetched_at = now() - interval '8 days' where ico = '00000043'");
    LoadStats later = areaLoader(ares(300)).loadInto(mpsv, MODIFIED, null);
    assertThat(aresPaths).containsExactly("00000043");
    assertThat(later.employersEnriched).isEqualTo(1);
    assertThat(later.adsNew).isZero();
    assertThat(later.adsChanged).isZero();
    assertThat(
            scalar(
                "select name || '|' || legal_form_label || '|' || municipality_code || '|' ||"
                    + " needs_enrichment || '|' || origin from company where ico = '00000043'"))
        .startsWith("Official 00000043 s.r.o.|")
        .endsWith("|999999|false|job_ad_employer");
    assertThat(scalar("select merge_key from job")).isEqualTo(mergeKey);
    assertThat(count("select count(*) from company where ico = '00000043'")).isEqualTo(1);
  }

  @Test
  void anAresErrorStillLoadsTheAd_andARESCountsAsDownAfterThreeInARow() throws Exception {
    var icos = List.of("00000051", "00000052", "00000053", "00000054");
    for (String ico : icos) {
      status.put(ico, 500);
    }
    List<String> ads = new ArrayList<>();
    for (int i = 0; i < icos.size(); i++) {
      ads.add(ad(i + 1, "Welder", icos.get(i), "Zorbex " + i + " s.r.o.", IN));
    }
    write(ads.toArray(String[]::new));

    LoadStats st = areaLoader(ares(300)).loadInto(mpsv, MODIFIED, null);

    assertThat(st.adsNew).isEqualTo(4);
    assertThat(st.rejected).isEmpty();
    assertThat(st.aresLookups).isEqualTo(3);
    assertThat(st.aresErrors).isEqualTo(3);
    assertThat(st.aresDeferred).isEqualTo(1);
    assertThat(st.employersPlaceholder).isEqualTo(4);
    assertThat(count("select count(*) from company where needs_enrichment")).isEqualTo(4);
    // an error is not cached: nothing says "not found"
    assertThat(count("select count(*) from ares_subject")).isZero();
  }

  @Test
  void theLookupCapDefersTheRestToLaterRuns_andRequestsAreSpacedOut() throws Exception {
    List<String> ads = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      ads.add(ad(i, "Welder", "0000006" + i, "Zorbex " + i + " s.r.o.", IN));
    }
    write(ads.toArray(String[]::new));

    LoadStats first = areaLoader(ares(2)).loadInto(mpsv, MODIFIED, null);
    assertThat(first.adsNew).isEqualTo(5);
    assertThat(first.aresLookups).isEqualTo(2);
    assertThat(first.employersAdded).isEqualTo(2);
    assertThat(first.employersPlaceholder).isEqualTo(3);
    assertThat(first.aresDeferred).isEqualTo(3);
    assertThat(aresPaths).containsExactly("00000061", "00000062");
    assertThat(aresTimes.get(1) - aresTimes.get(0)).isGreaterThanOrEqualTo(150_000_000L);

    // the placeholders are enriched, two per run, in IČO order
    aresPaths.clear();
    LoadStats second = areaLoader(ares(2)).loadInto(mpsv, MODIFIED, null);
    assertThat(second.adsNew).isZero();
    assertThat(second.employersEnriched).isEqualTo(2);
    assertThat(aresPaths).containsExactly("00000063", "00000064");
    LoadStats third = areaLoader(ares(2)).loadInto(mpsv, MODIFIED, null);
    assertThat(third.employersEnriched).isEqualTo(1);
    assertThat(count("select count(*) from company where needs_enrichment")).isZero();
  }

  @Test
  void aStaleNotFoundIsLookedUpAgainButOnlyAfterTheRecheckPeriod() throws Exception {
    status.put("00000071", 404);
    write(ad(1, "Welder", "00000071", "Zorbex s.r.o.", IN));
    var now = Clock.fixed(Instant.parse("2026-12-18T04:30:00Z"), ZoneOffset.UTC);
    areaLoader(ares(300, now)).loadInto(mpsv, MODIFIED, null);
    assertThat(aresPaths).hasSize(1);

    // 6 days later: trusted
    var sixDays = Clock.fixed(Instant.parse("2026-12-24T04:30:00Z"), ZoneOffset.UTC);
    areaLoader(ares(300, sixDays)).loadInto(mpsv, MODIFIED, null);
    assertThat(aresPaths).hasSize(1);
    // 8 days later: looked up again
    var eightDays = Clock.fixed(Instant.parse("2026-12-26T04:30:00Z"), ZoneOffset.UTC);
    areaLoader(ares(300, eightDays)).loadInto(mpsv, MODIFIED, null);
    assertThat(aresPaths).hasSize(2);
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
