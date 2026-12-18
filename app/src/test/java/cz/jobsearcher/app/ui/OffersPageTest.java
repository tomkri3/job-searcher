package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

class OffersPageTest extends UiTestBase {
  private static final String NB = "\u00a0";
  private static final Instant PREV = Instant.parse("2026-12-13T12:00:00Z");
  MockHttpSession session;

  @BeforeEach
  void init() throws Exception {
    seed.town("999999", "Testov");
    seed.town("999998", "Dolní Testov");
    seed.crawlRun("ok", "2026-12-18T05:00:00Z");
    session = login();
  }

  private String page(String url, jakarta.servlet.http.Cookie... cookies) throws Exception {
    MvcResult r =
        mvc.perform(withCookies(get(java.net.URI.create(url)).session(session), cookies))
            .andReturn();
    assertThat(r.getResponse().getStatus()).as(url).isEqualTo(200);
    return r.getResponse().getContentAsString();
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      withCookies(
          org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b,
          jakarta.servlet.http.Cookie... cookies) {
    return cookies.length == 0 ? b : b.cookie(cookies);
  }

  private String withVisit(String url) throws Exception {
    return page(url, visit(1, PREV));
  }

  private static int count(String html, String needle) {
    return html.split(Pattern.quote(needle), -1).length - 1;
  }

  private static int badges(String html) {
    return count(html, ">nové</span>");
  }

  @Test
  void groupsByTierWithLabelsAndHidesEmptyOnesAndTier9() throws Exception {
    seed.job(Seed.ad().title("Jazykový referent").tier(1).language(true, true));
    seed.job(Seed.ad().ico("00000002").employer("Quillon a.s.").title("Referent obchodu"));
    seed.job(Seed.ad().ico("00000003").employer("Blorp s.r.o.").title("Svářeč").tier(9));

    String html = page("/");
    assertThat(html).contains("Nabídky s testovacím jazykem");
    assertThat(html).contains("Další kancelářské pozice");
    assertThat(html).contains("Jazykový referent").contains("Referent obchodu");
    assertThat(html).doesNotContain("Svářeč");
    assertThat(html).doesNotContain("Ostatní pozice");

    String all = page("/?prace=vse");
    assertThat(all).contains("Svářeč").contains("Ostatní pozice");
    assertThat(all.indexOf("Nabídky s testovacím jazykem"))
        .isLessThan(all.indexOf("Další kancelářské pozice"))
        .isLessThan(all.indexOf("Ostatní pozice"));
  }

  @Test
  void anEmptyGroupIsNotShown() throws Exception {
    seed.job(Seed.ad().title("Referent obchodu"));
    String html = page("/");
    assertThat(html).doesNotContain("Nabídky s testovacím jazykem");
    assertThat(html).contains("Další kancelářské pozice");
  }

  @Test
  void newestFlatListHasNoGroupsAndIsSortedByDate() throws Exception {
    seed.job(Seed.ad().title("Starší referent").posted("2026-11-01"));
    seed.job(Seed.ad().ico("00000002").title("Novější referent").posted("2026-12-15"));
    seed.job(
        Seed.ad()
            .ico("00000003")
            .title("Jazykový referent")
            .tier(1)
            .language(true, true)
            .posted("2026-10-01"));
    String html = page("/?razeni=nove");
    assertThat(html).doesNotContain("Další kancelářské pozice").doesNotContain("<h2");
    assertThat(html.indexOf("Novější referent"))
        .isLessThan(html.indexOf("Starší referent"))
        .isLessThan(html.indexOf("Jazykový referent"));
  }

  @Test
  void everyFilterShowsADropdownArrow() throws Exception {
    String html = page("/");
    assertThat(html).contains("Hledat pozici, firmu…");
    String caret = "<span class=\"caret\"> ▾</span>";
    assertThat(html).contains("Město: <span>všechna</span>" + caret);
    assertThat(html).contains("Práce: <span>kancelářská</span>" + caret);
    assertThat(html).contains("Mzda: libovolná</span>" + caret);
    assertThat(html).contains("Nejlepší shoda</span>" + caret);
  }

  @Test
  void filterButtonCountsTheFiltersThatDifferFromTheDefault() throws Exception {
    seed.job(Seed.ad().title("Referent obchodu"));
    assertThat(page("/")).contains(">Filtry</summary>");
    String html = page("/?prace=vse&razeni=nove&mzda=30000");
    assertThat(html).contains(">Filtry<span> (3)</span></summary>");
  }

  @Test
  void bannerCountEqualsTheBadgesUnderTheCurrentFilters() throws Exception {
    // new = first seen after PREV (2026-12-13T12:00Z)
    seed.job(Seed.ad().title("Referent A").firstSeen("2026-12-16T08:00:00Z"));
    seed.job(
        Seed.ad()
            .ico("00000002")
            .title("Referent B")
            .firstSeen("2026-12-17T08:00:00Z")
            .town("999998"));
    seed.job(Seed.ad().ico("00000003").title("Referent C").firstSeen("2026-12-17T09:00:00Z"));
    seed.job(Seed.ad().ico("00000004").title("Referent D").firstSeen("2026-12-01T09:00:00Z"));
    seed.job(Seed.ad().ico("00000005").title("Svářeč").tier(9).firstSeen("2026-12-17T09:00:00Z"));

    String html = withVisit("/");
    assertThat(html).contains("3 nové nabídky od vaší poslední návštěvy (13. 12.)");
    assertThat(badges(html)).isEqualTo(3);

    String town = withVisit("/?mesto=999998");
    assertThat(town).contains("1 nová nabídka od vaší poslední návštěvy");
    assertThat(badges(town)).isEqualTo(1);

    String all = withVisit("/?prace=vse");
    assertThat(all).contains("4 nové nabídky");
    assertThat(badges(all)).isEqualTo(4);

    String search = withVisit("/?q=referent%20c");
    assertThat(search).contains("1 nová nabídka");
    assertThat(badges(search)).isEqualTo(1);

    String onlyNew = withVisit("/?nove=1");
    assertThat(onlyNew).contains("3 nové nabídky").contains("Zobrazit všechny");
    assertThat(onlyNew).doesNotContain("Referent D");
    assertThat(badges(onlyNew)).isEqualTo(3);
    assertThat(html).contains("Zobrazit jen nové");
  }

  @Test
  void noPreviousVisitMarksNothingAndHidesTheBanner() throws Exception {
    seed.job(Seed.ad().title("Referent A").firstSeen("2026-12-17T08:00:00Z"));
    MvcResult r = mvc.perform(get("/").session(session)).andReturn();
    String html = r.getResponse().getContentAsString();
    assertThat(html).doesNotContain("od vaší poslední návštěvy").doesNotContain(">nové</span>");
    // the visit starts now: current start cookie set, no previous one
    assertThat(r.getResponse().getHeaders("Set-Cookie"))
        .anyMatch(c -> c.startsWith("js_cur=" + NOW.getEpochSecond()))
        .noneMatch(c -> c.startsWith("js_prev="))
        .allMatch(c -> c.contains("HttpOnly") && c.contains("SameSite=Strict"));
    // a repeat visit within the hour keeps both cookies as they are
    MvcResult again = mvc.perform(get("/").session(session).cookie(visit(1, null))).andReturn();
    assertThat(again.getResponse().getHeaders("Set-Cookie")).isEmpty();
  }

  @Test
  void aRequestMoreThanThreeHoursAfterTheVisitStartedStartsANewVisit() throws Exception {
    seed.job(Seed.ad().title("Referent A").firstSeen("2026-12-17T08:00:00Z"));
    Instant oldStart = NOW.minusSeconds(4 * 3600);
    MvcResult r = mvc.perform(get("/").session(session).cookie(visit(4, PREV))).andReturn();
    assertThat(r.getResponse().getHeaders("Set-Cookie"))
        .anyMatch(c -> c.startsWith("js_cur=" + NOW.getEpochSecond()))
        .anyMatch(c -> c.startsWith("js_prev=" + oldStart.getEpochSecond()));
    // previous := the old visit start (4 h ago), so a job first seen 1 h ago is new, 5 h ago is not
    seed.job(Seed.ad().ico("00000002").title("Referent B").firstSeen("2026-12-18T08:00:00Z"));
    String html =
        mvc.perform(get("/").session(session).cookie(visit(4, PREV)))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(html).contains("1 nová nabídka od vaší poslední návštěvy (18. 12.)");
    // within 3 hours: nothing changes
    MvcResult within = mvc.perform(get("/").session(session).cookie(visit(2, PREV))).andReturn();
    assertThat(within.getResponse().getHeaders("Set-Cookie")).isEmpty();
  }

  @Test
  void wageFiltersUseTheLargerValueAndHourlyRatesAndExcludeNoWageOnlyWhileSet() throws Exception {
    seed.job(Seed.ad().title("Mzda měsíční").wage("20000", "35000", "month"));
    seed.job(Seed.ad().ico("00000002").title("Mzda hodinová").wage("150", null, "hour")); // 24 000
    seed.job(Seed.ad().ico("00000003").title("Mzda žádná").wage(null, null, "month"));
    seed.job(Seed.ad().ico("00000004").title("Mzda nízká").wage("18000", null, "month"));

    String none = page("/");
    assertThat(none).contains("Mzda měsíční", "Mzda hodinová", "Mzda žádná", "Mzda nízká");

    String f30 = page("/?mzda=30000");
    assertThat(f30)
        .contains("Mzda měsíční")
        .doesNotContain("Mzda hodinová", "Mzda žádná", "Mzda nízká");
    assertThat(f30).contains("Mzda od 30" + NB + "000" + NB + "Kč");

    String f24 = page("/?mzda=24000");
    assertThat(f24)
        .contains("Mzda měsíční", "Mzda hodinová")
        .doesNotContain("Mzda žádná", "Mzda nízká");
    String f24b = page("/?mzda=24001");
    assertThat(f24b).doesNotContain("Mzda hodinová");
    String blank = page("/?mzda=");
    assertThat(blank).contains("Mzda žádná");
  }

  @Test
  void rowShowsWagesPostedDateLineAndVacancies() throws Exception {
    seed.job(
        Seed.ad().title("Rozsah").wage("24900", "30000", "month").places(3).posted("2026-11-09"));
    seed.job(Seed.ad().ico("00000002").title("Jen od").wage("30000", null, "month"));
    seed.job(
        Seed.ad()
            .ico("00000003")
            .title("Hodinová")
            .wage("148.3", "180", "hour")
            .education("bakal"));
    String html = page("/");
    assertThat(html).contains("24" + NB + "900–30" + NB + "000" + NB + "Kč");
    assertThat(html).contains("od 30" + NB + "000" + NB + "Kč");
    assertThat(html).contains("148,3–180" + NB + "Kč/hod");
    assertThat(html).contains("9. 11.");
    assertThat(html)
        .contains("Zorbex s.r.o. · Testov · 3 volná místa · střední odborné · plný úvazek");
    assertThat(html).contains("vysokoškolské (bakalář)");
    assertThat(html).contains("Hrubá mzda měsíčně").contains("Uložit").contains("Skrýt");
  }

  @Test
  void townAndSearchFilters() throws Exception {
    seed.job(Seed.ad().title("Referent Testov"));
    seed.job(
        Seed.ad().ico("00000002").employer("Quillon a.s.").title("Referent Dolní").town("999998"));
    assertThat(page("/?mesto=999998")).contains("Referent Dolní").doesNotContain("Referent Testov");
    assertThat(page("/?mesto=999998&mesto=999999")).contains("Referent Dolní", "Referent Testov");
    assertThat(page("/?q=quillon")).contains("Referent Dolní").doesNotContain("Referent Testov");
    assertThat(page("/?q=REFERENT%20dolni"))
        .contains("Referent Dolní")
        .doesNotContain("Referent Testov");
    assertThat(page("/?firma=00000002"))
        .contains("Referent Dolní")
        .doesNotContain("Referent Testov");
  }

  @Test
  void reasonLinesInWordsForTheLanguageGroup() throws Exception {
    seed.job(Seed.ad().title("Jazyk teď").tier(1).language(true, true));
    long old =
        seed.job(
            Seed.ad()
                .ico("00000002")
                .title("Jazyk dřív")
                .tier(1)
                .language(true, false)
                .posted("2026-11-09"));
    seed.ad(
        old,
        Seed.ad().ico("00000002").title("Jazyk dřív").language(true, true).posted("2026-03-23"));
    seed.job(
        Seed.ad()
            .ico("00000003")
            .title("Jazyk technický")
            .tier(1)
            .language(true, true)
            .technical(true));
    seed.job(
        Seed.ad()
            .ico("00000004")
            .title("Jazyk manuální")
            .tier(1)
            .language(true, true)
            .manual(true));
    seed.job(
        Seed.ad()
            .ico("00000005")
            .title("Jazyk oboje")
            .tier(1)
            .language(true, true)
            .technical(true)
            .manual(true));
    seed.job(Seed.ad().ico("00000006").title("Bez jazyka manuální").tier(9).manual(true));
    String html = page("/");
    assertThat(html).contains("Testovací jazyk uvedena v inzerátu");
    assertThat(html)
        .contains(
            "Testovací jazyk uvedena v inzerátu · Pozor: podle Úřadu práce spíš manuální práce");
    assertThat(html)
        .doesNotContain("technická práce · Pozor: podle Úřadu práce spíš manuální práce");
    assertThat(html.split("spíš manuální práce", -1).length - 1).isEqualTo(1);
    assertThat(html)
        .contains(
            "Pozor: testovací jazyk uvedena jen ve starším inzerátu (23. 3.), novější ji neuvádí");
    assertThat(html)
        .contains(
            "Testovací jazyk uvedena v inzerátu · Pozor: podle Úřadu práce spíš technická práce");
  }

  @Test
  void similarOfferOfTheSameEmployerTownAndWage() throws Exception {
    seed.job(Seed.ad().title("Referent nákupu").wage("30000", null, "month"));
    seed.job(Seed.ad().title("Referent prodeje").wage("30000", null, "month"));
    seed.job(Seed.ad().title("Referent jinde").wage("30000", null, "month").town("999998"));
    seed.job(Seed.ad().title("Referent levně").wage("20000", null, "month"));
    // same employer, town and wage, but another CZ-ISCO major group, or a missing code
    seed.job(Seed.ad().title("Kuchař").wage("30000", null, "month").isco("51200"));
    seed.job(Seed.ad().title("Řidič").wage("30000", null, "month").isco(null));
    String html = page("/");
    assertThat(html).contains("Podobná nabídka stejné firmy: Referent prodeje");
    assertThat(html).contains("Podobná nabídka stejné firmy: Referent nákupu");
    assertThat(html).doesNotContain("Podobná nabídka stejné firmy: Referent jinde");
    assertThat(html).doesNotContain("Podobná nabídka stejné firmy: Referent levně");
    assertThat(html).doesNotContain("stejné firmy: Kuchař").doesNotContain("stejné firmy: Řidič");
  }

  @Test
  void onlyOpenJobsWithAnAreaLocationAreListed() throws Exception {
    seed.job(Seed.ad().title("Otevřená"));
    seed.job(Seed.ad().ico("00000002").title("Zavřená").tier(3));
    jdbc.update(
        "update job set status = 'closed' where id = (select id from job order by id desc limit 1)");
    long outside = seed.job(Seed.ad().ico("00000003").title("Mimo oblast"));
    jdbc.update(
        "update job_ad_location set in_area = false where ad_id in (select id from job_ad where job_id = ?)",
        outside);
    String html = page("/");
    assertThat(html).contains("Otevřená").doesNotContain("Zavřená").doesNotContain("Mimo oblast");
  }

  @Test
  void lastUpdateIsTheLatestSuccessfulRunOfAnySource() throws Exception {
    seed.job(Seed.ad().title("Nabídka"));
    jdbc.update(
        "insert into crawl_run (source_code, started_at, finished_at, status, ads_seen, ads_new,"
            + " ads_changed, ads_closed) values ('jenprace', '2026-12-19T01:00:00Z',"
            + " '2026-12-19T01:05:00Z', 'ok', 1, 1, 0, 0)");
    jdbc.update(
        "insert into crawl_run (source_code, started_at, finished_at, status, ads_seen, ads_new,"
            + " ads_changed, ads_closed) values ('easyprace', '2026-12-20T01:00:00Z',"
            + " '2026-12-20T01:05:00Z', 'failed', 0, 0, 0, 0)");
    assertThat(page("/"))
        .contains("Nabídky z Úřadu práce a pracovních portálů, aktualizováno <span>19. 12.</span>");
  }

  @Test
  void appBarShowsTabsWithCountsAndTheLastUpdate() throws Exception {
    long a = seed.job(Seed.ad().title("Uložená"));
    long b = seed.job(Seed.ad().ico("00000002").title("Odpovězená"));
    long c = seed.job(Seed.ad().ico("00000003").title("Skrytá"));
    long d = seed.job(Seed.ad().ico("00000004").title("Skrytá dva"));
    seed.review(a, "saved");
    seed.review(b, "applied");
    seed.review(c, "hidden");
    seed.review(d, "hidden");
    String html = page("/");
    assertThat(html).contains("Hledání práce");
    assertThat(html).containsPattern("Uložené \\(<span>1</span>\\)");
    assertThat(html).containsPattern("Odpovězeno \\(<span>1</span>\\)");
    assertThat(html).containsPattern("Skryté \\(<span>2</span>\\)");
    assertThat(html)
        .contains("Nabídky z Úřadu práce a pracovních portálů, aktualizováno <span>18. 12.</span>");
    // hidden never in Nabídky; saved and applied stay
    assertThat(html).doesNotContain("Skrytá").contains("Uložená", "Odpovězená");

    assertThat(page("/ulozene")).contains("Uložená").doesNotContain("Odpovězená");
    assertThat(page("/odpovezeno")).contains("Odpovězená").doesNotContain("Uložená");
    String hidden = page("/skryte");
    assertThat(hidden).contains("Skrytá", "Skrytá dva").contains(">Vrátit</button>");
  }

  @Test
  void educationFilterKeepsUnknownAndDropsHigherRequirements() throws Exception {
    seed.job(Seed.ad().title("Bez uvedeného").education(null));
    seed.job(Seed.ad().ico("00000002").title("Základní práce").education("zaklPraktSkol"));
    seed.job(Seed.ad().ico("00000003").title("Maturitní práce").education("usoSMat"));
    seed.job(Seed.ad().ico("00000004").title("Vysokoškolská práce").education("bakal"));

    String any = page("/");
    assertThat(any).contains("Bez uvedeného", "Základní práce", "Maturitní práce");
    assertThat(any).contains("Vysokoškolská práce").contains("Vzdělání: <span>jakékoli</span>");
    assertThat(page("/?vzdelani=")).contains("Vysokoškolská práce");
    assertThat(page("/?vzdelani=nesmysl")).contains("Vysokoškolská práce");

    String basic = page("/?vzdelani=zakladni");
    assertThat(basic).contains("Bez uvedeného", "Základní práce");
    assertThat(basic).doesNotContain("Maturitní práce").doesNotContain("Vysokoškolská práce");

    String matura = page("/?vzdelani=maturita");
    assertThat(matura).contains("Bez uvedeného", "Základní práce", "Maturitní práce");
    assertThat(matura).doesNotContain("Vysokoškolská práce");
    assertThat(matura).contains("Vzdělání: <span>nejvýše maturita</span>");
    assertThat(matura).contains("Nabídky bez uvedeného vzdělání se zobrazují vždy.");
    assertThat(matura).containsPattern("value=\"maturita\"[^>]*checked");

    assertThat(page("/?vzdelani=vs")).contains("Vysokoškolská práce");
  }

  @Test
  void educationCountsAsAnActiveFilterAndSurvivesInLinks() throws Exception {
    seed.job(Seed.ad().title("Referent obchodu"));
    assertThat(page("/?vzdelani=vyuceni"))
        .contains(">Filtry<span> (1)</span></summary>")
        .contains("vzdelani=vyuceni");
    assertThat(page("/?prace=vse&vzdelani=vyuceni")).contains(">Filtry<span> (2)</span></summary>");
  }
}
