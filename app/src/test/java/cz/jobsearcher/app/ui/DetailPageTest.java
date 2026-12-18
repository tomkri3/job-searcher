package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

class DetailPageTest extends UiTestBase {
  MockHttpSession session;

  @BeforeEach
  void init() throws Exception {
    seed.town("999999", "Testov");
    seed.company("00000001", "Zorbex s.r.o.", "Praha");
    session = login();
  }

  private String page(long job) throws Exception {
    var r = mvc.perform(get("/nabidka/" + job).session(session)).andReturn();
    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    return r.getResponse().getContentAsString();
  }

  /** Two open listings that differ in education, language and start. */
  private long twoListings() {
    long job =
        seed.job(
            Seed.ad()
                .title("Asistent testů")
                .tier(1)
                .language(true, false)
                .sourceId("5001")
                .posted("2026-11-09")
                .education("zaklPraktSkol")
                .start("2027-01-01")
                .firstSeen("2026-03-20T08:00:00Z"));
    seed.ad(
        job,
        Seed.ad()
            .title("Asistent testů")
            .language(true, true)
            .sourceId("4001")
            .posted("2026-03-23")
            .education("bakal")
            .start("2026-05-06"));
    return job;
  }

  @Test
  void requirementsTableShowsOneColumnPerListingAndShadesDifferingRows() throws Exception {
    String html = page(twoListings());
    assertThat(html)
        .contains("Novější inzerát, 9. 11. 2026")
        .contains("Starší inzerát, 23. 3. 2026");
    assertThat(html).contains("Požadavky");
    // newest first within each row
    assertThat(html)
        .containsPattern(
            "Vzdělání</th>\\s*<td>základní</td>\\s*<td>vysokoškolské \\(bakalář\\)</td>");
    assertThat(html)
        .containsPattern("Testovací jazyk</th>\\s*<td>nezmiňuje</td>\\s*<td>uvedena</td>");
    assertThat(html).containsPattern("Nástup</th>\\s*<td>1. 1. 2027</td>\\s*<td>6. 5. 2026</td>");
    // same wage and contract in both: those rows are not shaded
    assertThat(html).containsPattern("<tr class=\"differs\">\\s*<th scope=\"row\">Vzdělání");
    assertThat(html).containsPattern("<tr class=\"differs\">\\s*<th scope=\"row\">Testovací jazyk");
    assertThat(html).containsPattern("<tr class=\"differs\">\\s*<th scope=\"row\">Nástup");
    assertThat(html).containsPattern("<tr>\\s*<th scope=\"row\">Mzda");
    assertThat(html).containsPattern("<tr>\\s*<th scope=\"row\">Úvazek");
    assertThat(html).contains("Nejste si jisti, co platí? Zeptejte se zaměstnavatele.");
  }

  @Test
  void sentenceAboutTheNewestListing() throws Exception {
    String html = page(twoListings());
    assertThat(html)
        .contains("Novější inzerát (9. 11.): stačí základní vzdělání, testovací jazyk neuvedena.");
  }

  @Test
  void applyLinkOpensTheNewestListingFromTheTemplateAndOlderOnesAreLinked() throws Exception {
    String html = page(twoListings());
    assertThat(html)
        .contains("href=\"https://up.gov.cz/volna-mista-v-cr#/volna-mista-detail/5001\"");
    assertThat(html).contains("Odpovědět na inzerát ↗");
    assertThat(html)
        .contains("Otevře inzerát z 9. 11. na portálu Úřadu práce, kde je i kontakt na firmu");
    assertThat(html)
        .contains("href=\"https://up.gov.cz/volna-mista-v-cr#/volna-mista-detail/4001\"");
    assertThat(html).contains("Starší inzerát z 23. 3.");
  }

  @Test
  void manualWorkChipOnlyForTierOneAndTechnicalWins() throws Exception {
    long manual = seed.job(Seed.ad().ico("00000003").tier(1).language(true, true).manual(true));
    assertThat(page(manual)).contains("Podle Úřadu práce spíš manuální práce");
    long both =
        seed.job(
            Seed.ad().ico("00000004").tier(1).language(true, true).manual(true).technical(true));
    String bothHtml = page(both);
    assertThat(bothHtml).contains("Podle Úřadu práce spíš technická práce");
    assertThat(bothHtml).doesNotContain("spíš manuální práce");
    long lower = seed.job(Seed.ad().ico("00000005").tier(9).manual(true));
    assertThat(page(lower)).doesNotContain("spíš manuální práce");
  }

  @Test
  void chipsForCaveatActiveAndLongRunningPosition() throws Exception {
    String html = page(twoListings());
    assertThat(html).contains("Testovací jazyk jen ve starším inzerátu");
    assertThat(html).contains("Inzerát je aktivní");
    assertThat(html).contains("Firma tuto pozici inzeruje od března 2026");

    long fresh =
        seed.job(
            Seed.ad()
                .ico("00000002")
                .title("Nový")
                .firstSeen("2026-12-10T08:00:00Z")
                .posted("2026-12-10"));
    String freshHtml = page(fresh);
    assertThat(freshHtml).doesNotContain("Firma tuto pozici inzeruje od");
  }

  @Test
  void singleListingShowsASimpleList() throws Exception {
    long job = seed.job(Seed.ad().title("Jediný").wage("30000", null, "month").places(2));
    String html = page(job);
    assertThat(html).contains("<dl class=\"req-list\">");
    assertThat(html).doesNotContain("Novější inzerát (").doesNotContain("Nejste si jisti");
    assertThat(html).contains("od 30 000 Kč měsíčně");
    assertThat(html).contains("Volná místa: <span>2</span>");
  }

  @Test
  void aboutThePositionAndMapLink() throws Exception {
    long job = seed.job(Seed.ad().title("Mapa").address("Ozubená 12, Čtvrť"));
    String html = page(job);
    assertThat(html).contains("Pracovní doba: <span>plný úvazek, jedna směna</span>");
    assertThat(html).contains("Místo práce: <span>Ozubená 12, Čtvrť, 999 01 Testov</span>");
    assertThat(html)
        .contains(
            "href=\"https://mapy.cz/zakladni?q=Ozuben%C3%A1+12%2C+%C4%8Ctvr%C5%A5%2C+999+01+Testov\"");
    assertThat(html).contains("Zobrazit na mapě ↗");
  }

  @Test
  void descriptionIsEscapedTextWithLineBreaksKept() throws Exception {
    long job =
        seed.job(
            Seed.ad()
                .title("Popis")
                .description("Řádek 1\n<script>alert(1)</script>\n<b>tučně</b>"));
    String html = page(job);
    assertThat(html).doesNotContain("<script>alert(1)</script>").doesNotContain("<b>tučně</b>");
    assertThat(html).contains("&lt;script&gt;alert(1)&lt;/script&gt;");
    assertThat(html).contains("Řádek 1\n&lt;script&gt;");
    assertThat(html).contains("Popis práce (z novějšího inzerátu)");
  }

  @Test
  void aboutTheCompanyWithOtherOpenJobsAndTheEmployerFilterLink() throws Exception {
    seed.company("00000001", "Zorbex s.r.o.", "Praha");
    long job = seed.job(Seed.ad().title("Hlavní"));
    long other = seed.job(Seed.ad().title("Druhá pozice"));
    long hidden = seed.job(Seed.ad().title("Skrytá pozice"));
    seed.review(hidden, "hidden");
    seed.job(Seed.ad().ico("00000009").employer("Jiná firma").title("Cizí pozice"));
    String html = page(job);
    assertThat(html).contains("sídlo: <span>Praha</span>");
    assertThat(html).contains("Všechny nabídky firmy ›").contains("href=\"/?firma=00000001\"");
    assertThat(html).contains("href=\"/nabidka/" + other + "\"").contains("Druhá pozice");
    assertThat(html).doesNotContain("Skrytá pozice").doesNotContain("Cizí pozice");
  }

  @Test
  void buttonsReflectTheStateAndNoContactIsShown() throws Exception {
    long job = seed.job(Seed.ad().title("Stav"));
    assertThat(page(job))
        .contains("☆ Uložit")
        .contains("Nezajímá mě")
        .contains("Už jsem odpověděl/a")
        .contains("Uložit poznámku")
        .contains("‹ Zpět na nabídky");
    seed.review(job, "saved");
    assertThat(page(job)).contains("★ Uloženo");
  }

  @Test
  void unknownOrClosedJobIs404() throws Exception {
    long job = seed.job(Seed.ad().title("Zavřená"));
    jdbc.update("update job set status = 'closed'");
    assertThat(
            mvc.perform(get("/nabidka/" + job).session(session))
                .andReturn()
                .getResponse()
                .getStatus())
        .isEqualTo(404);
    assertThat(
            mvc.perform(get("/nabidka/424242").session(session))
                .andReturn()
                .getResponse()
                .getStatus())
        .isEqualTo(404);
  }

  @Test
  void aBoardAdLinksToItsOwnUrl_withoutAnEmployerLinkForANullIco_andListsTheOtherSources()
      throws Exception {
    long job = seed.job(Seed.ad().title("Skladník").tier(2).sourceId("7001").posted("2026-12-10"));
    jdbc.update("update job set employer_ico = null where id = ?", job);
    jdbc.update(
        "update job_ad set source_code = 'jenprace', url = 'https://jobs.example.test/ad/7001',"
            + " employer_ico = null, employer_name = 'Nobody Ltd' where job_id = ?",
        job);
    seed.ad(job, Seed.ad().title("Skladník").sourceId("8001").posted("2026-12-01"));
    String html = page(job);
    assertThat(html)
        .contains("href=\"https://jobs.example.test/ad/7001\"")
        .contains("Otevře inzerát na jenprace.cz, kde je i kontakt na firmu.")
        .contains("Stejná nabídka je i na:")
        .contains("Úřad práce")
        .doesNotContain("Všechny nabídky firmy")
        .doesNotContain("spíš technická")
        .doesNotContain("spíš manuální");
  }
}
