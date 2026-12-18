package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The map page and its data: session, filters, grouping, hidden jobs, jobs without a place. */
class MapPageTest extends UiTestBase {
  private final JsonMapper json = JsonMapper.builder().build();

  @BeforeEach
  void cleanPoints() {
    jdbc.execute("truncate geo_point");
  }

  private void point(String kind, String code, Double lat, Double lon) {
    jdbc.update(
        "insert into geo_point (kind, code, lat, lon) values (?,?,?,?)", kind, code, lat, lon);
  }

  private long job(Seed.Ad ad, String address) {
    long id = seed.job(ad);
    if (address != null) {
      jdbc.update(
          "update job_ad_location set ruian_address_code = ? where ad_id in"
              + " (select id from job_ad where job_id = ?)",
          address,
          id);
    }
    return id;
  }

  private JsonNode data(String url) throws Exception {
    var r = mvc.perform(get(url).session(login())).andReturn().getResponse();
    assertThat(r.getStatus()).isEqualTo(200);
    assertThat(r.getContentType()).startsWith("application/json");
    return json.readTree(r.getContentAsString());
  }

  @Test
  void bothMapPathsNeedASession() throws Exception {
    for (String path : new String[] {"/mapa", "/mapa/data", "/mapa?q=x", "/admin/souradnice"}) {
      var r = mvc.perform(get(path)).andReturn().getResponse();
      assertThat(r.getStatus()).as(path).isEqualTo(302);
      assertThat(r.getHeader("Location")).as(path).isEqualTo("/prihlaseni");
    }
  }

  @Test
  void theMapLibrariesAreServedFromTheAppWithoutASession() throws Exception {
    for (String path :
        new String[] {
          "/webjars/leaflet/1.9.4/dist/leaflet.js",
          "/webjars/leaflet/1.9.4/dist/leaflet.css",
          "/webjars/leaflet.markercluster/1.5.3/dist/leaflet.markercluster.js",
          "/webjars/leaflet.markercluster/1.5.3/dist/MarkerCluster.css",
          "/assets/map.js",
          "/assets/map.css"
        }) {
      assertThat(mvc.perform(get(path)).andReturn().getResponse().getStatus())
          .as(path)
          .isEqualTo(200);
    }
    // anything else outside the UI stays behind the API token
    assertThat(mvc.perform(get("/webjars/other/1.0/x.js")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
  }

  /**
   * The map height must come from the layout (a one-screen flex column), not from arithmetic that
   * goes stale when the legend or a wrapped filter line appears after the first measurement.
   */
  @Test
  void theMapIsSizedByTheLayoutNotByScript() throws Exception {
    var css = mvc.perform(get("/assets/map.css")).andReturn().getResponse().getContentAsString();
    var js = mvc.perform(get("/assets/map.js")).andReturn().getResponse().getContentAsString();
    assertThat(css).contains("body.mappage").contains("100dvh").contains("flex: 1 1 auto");
    assertThat(css).doesNotContain("calc(100");
    assertThat(js).doesNotContain("style.height").doesNotContain("innerHeight");
  }

  @Test
  void thePageHasTheTabTheMapAndALinkBackToTheListWithTheSameFilters() throws Exception {
    seed.town("500001", "Testov");
    var html =
        mvc.perform(get("/mapa?q=zorbex&mesto=500001").session(login()))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(html)
        .contains("href=\"/mapa\"")
        .contains("id=\"map\"")
        .contains("/webjars/leaflet/1.9.4/dist/leaflet.js")
        .contains("href=\"/?q=zorbex&amp;mesto=500001\"")
        .contains("data-url=\"/mapa/data?q=zorbex&amp;mesto=500001\"")
        .contains("Upravit filtry")
        .contains("„zorbex“")
        .doesNotContain("cdn")
        .doesNotContain("unpkg");
  }

  @Test
  void jobsAtTheSamePointShareOneMarkerAndTheTierColoursTheBestGroup() throws Exception {
    seed.town("500001", "Testov");
    point("address", "100001", 50.1, 15.1);
    point("municipality", "500001", 50.5, 15.5);
    job(Seed.ad().town("500001").title("Účetní").tier(3), "100001");
    job(Seed.ad().town("500001").title("Referent").tier(1).language(true, true), "100001");
    job(Seed.ad().town("500001").title("Bez adresy").tier(2), null); // town point only

    var d = data("/mapa/data");

    assertThat(d.get("total").asInt()).isEqualTo(3);
    assertThat(d.get("unplaced").asInt()).isZero();
    assertThat(d.get("points")).hasSize(2);
    JsonNode shared = null;
    for (JsonNode p : d.get("points")) {
      if (p.get("lat").asDouble() == 50.1) {
        shared = p;
      }
    }
    assertThat(shared).isNotNull();
    assertThat(shared.get("jobs")).hasSize(2);
    assertThat(shared.get("tier").asInt()).isEqualTo(1);
    JsonNode first = shared.get("jobs").get(0);
    assertThat(first.get("id").asLong()).isPositive();
    assertThat(first.get("employer").asString()).isEqualTo("Zorbex s.r.o.");
    assertThat(first.has("wage")).isTrue();
    assertThat(first.has("fresh")).isTrue();
    assertThat(d.get("groups").get(0).get("label").asString())
        .isEqualTo("Nabídky s testovacím jazykem");
  }

  @Test
  void hiddenJobsAndJobsWithoutAPointAreHandledAndCounted() throws Exception {
    seed.town("500001", "Testov");
    seed.town("500002", "Jinov");
    point("address", "100001", 50.1, 15.1);
    point("address", "100002", null, null); // failed lookup
    long hidden = job(Seed.ad().town("500001").title("Skrytá"), "100001");
    seed.review(hidden, "hidden");
    job(Seed.ad().town("500001").title("Viditelná"), "100001");
    job(Seed.ad().title("Neznámé místo").town("500002"), "100002");

    var d = data("/mapa/data");

    assertThat(d.get("total").asInt()).isEqualTo(2);
    assertThat(d.get("unplaced").asInt()).isEqualTo(1);
    assertThat(d.get("points")).hasSize(1);
    assertThat(d.get("points").get(0).get("jobs")).hasSize(1);
    assertThat(d.get("points").get(0).get("jobs").get(0).get("title").asString())
        .isEqualTo("Viditelná");
  }

  @Test
  void theMapUsesTheFiltersOfTheList() throws Exception {
    seed.town("500001", "Testov");
    seed.town("500002", "Jinov");
    point("municipality", "500001", 50.1, 15.1);
    point("municipality", "500002", 50.9, 15.9);
    job(Seed.ad().title("Účetní").town("500001"), null);
    job(Seed.ad().title("Skladník").town("500002").tier(9), null);

    assertThat(data("/mapa/data").get("points")).hasSize(1); // tier 9 is off by default
    assertThat(data("/mapa/data?prace=vse").get("points")).hasSize(2);
    assertThat(data("/mapa/data?prace=vse&mesto=500002").get("points")).hasSize(1);
    assertThat(data("/mapa/data?q=ucetni").get("total").asInt()).isEqualTo(1);
    assertThat(data("/mapa/data?q=nic").get("points")).isEmpty();
  }

  @Test
  void theNewBadgeFollowsTheVisit() throws Exception {
    seed.town("500001", "Testov");
    point("municipality", "500001", 50.1, 15.1);
    job(Seed.ad().town("500001").title("Čerstvá").firstSeen("2026-12-17T12:00:00Z"), null);
    var r =
        mvc.perform(
                get("/mapa/data")
                    .session(login())
                    .cookie(visit(1, java.time.Instant.parse("2026-12-16T12:00:00Z"))))
            .andReturn()
            .getResponse();
    var d = json.readTree(r.getContentAsString());
    assertThat(d.get("points").get(0).get("jobs").get(0).get("fresh").asBoolean()).isTrue();
  }

  @Test
  void theMapRespectsTheEducationFilterAndKeepsItInTheLinks() throws Exception {
    seed.town("500001", "Testov");
    point("municipality", "500001", 50.1, 15.1);
    job(Seed.ad().title("Účetní").town("500001").education("bakal"), null);
    job(Seed.ad().ico("00000002").title("Skladník").town("500001").education(null), null);
    job(
        Seed.ad().ico("00000003").title("Pomocník").town("500001").education("zaklPraktSkol"),
        null);

    assertThat(data("/mapa/data").get("total").asInt()).isEqualTo(3);
    assertThat(data("/mapa/data?vzdelani=zakladni").get("total").asInt()).isEqualTo(2);
    assertThat(data("/mapa/data?vzdelani=vs").get("total").asInt()).isEqualTo(3);

    var html =
        mvc.perform(get("/mapa?vzdelani=maturita").session(login()))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(html).contains("vzdělání nejvýše maturita");
    assertThat(html).contains("href=\"/?vzdelani=maturita\"");
    assertThat(html).contains("/mapa/data?vzdelani=maturita");
  }
}
