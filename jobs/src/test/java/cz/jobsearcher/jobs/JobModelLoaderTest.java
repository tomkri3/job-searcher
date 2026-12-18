package cz.jobsearcher.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Fictional MPSV-shaped data only: invented employers, IČOs and municipality codes. */
@Testcontainers
class JobModelLoaderTest {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final String ZORBEX = "00012345";
  static final String QUILLON = "00054321";
  static final String GHOST = "00099999";
  static final Instant MODIFIED = Instant.parse("2026-12-17T22:09:32Z");

  @TempDir Path dir;
  DataSource ds;
  JobModelLoader loader;
  Path mpsv;
  Path res;

  @BeforeEach
  void setUp() throws Exception {
    var d = new PGSimpleDataSource();
    d.setUrl(PG.getJdbcUrl());
    d.setUser(PG.getUsername());
    d.setPassword(PG.getPassword());
    ds = d;
    sql("drop schema public cascade; create schema public");
    JobModelLoader.migrate(ds);
    loader =
        new JobModelLoader(
            ds, new Area(Set.of("999999")), LanguageMatch.of("volapük\\w*|volapuk", "volJ"));
    mpsv = dir.resolve("volna-mista.json");
    res = dir.resolve("res.csv");
    Files.writeString(
        res,
        "ICO,OKRESLAU,DDATVZN,DDATZAN,ZPZAN,DDATPAKT,FORMA,ROSFORMA,KATPO,NACE,NACE2025,ICZUJ,"
            + "FIRMA,CISS2010,KODADM,TEXTADR,PSC,OBEC_TEXT,COBCE_TEXT,ULICE_TEXT,TYPCDOM,CDOM,"
            + "COR,DATPLAT,PRIZNAK\n"
            + QUILLON
            + ",CZ9999,2000-01-01,,,2026-01-01,112,112,000,62010,62010,999997,"
            + "\"Quillon Works s.r.o.\",,1,\"\",00000,Faketown,,Nowhere,1,1,,2026-12-15,\n",
        StandardCharsets.UTF_8);
    // the area list: one known company
    Path list = dir.resolve("companies.jsonl");
    Files.writeString(
        list,
        "{\"ico\":\""
            + ZORBEX
            + "\",\"name\":\"Zorbex Machines s.r.o.\",\"legalFormCode\":\"112\","
            + "\"legalFormLabel\":\"s.r.o.\",\"naturalPerson\":false,\"katpoCode\":\"240\","
            + "\"minEmployees\":50,\"maxEmployees\":99,\"nace\":\"28000\","
            + "\"districtCode\":\"CZ9999\",\"municipalityCode\":\"999999\","
            + "\"municipalityName\":\"Faketown\",\"addressText\":\"Nowhere 1\","
            + "\"postalCode\":\"00000\",\"ruianAddressCode\":\"1\"}\n",
        StandardCharsets.UTF_8);
    assertThat(loader.loadAreaList(list)).isEqualTo(1);
  }

  // ---------------------------------------------------------------- builders

  private static ObjectNode ad(long id, String title, String ico, String name) {
    ObjectNode a = JSON.createObjectNode();
    a.put("portalId", id);
    a.put("id", "VolneMisto/" + id);
    a.put("datumVlozeni", "2026-12-01T00:00:00.000Z");
    a.put("datumZmeny", "2026-12-10T08:00:00.000Z");
    a.put("mesicniMzdaOd", 30000);
    a.putNull("mesicniMzdaDo");
    a.put("pocetHodinTydne", 40);
    a.put("pocetMist", 1);
    a.putObject("pozadovanaProfese").put("cs", title);
    a.putNull("expirace");
    a.put("terminZahajeniPracovnihoPomeru", "2027-01-01");
    a.putObject("minPozadovaneVzdelani").put("id", "VzdelaniDetailniKategorie/bakal");
    a.putObject("smennost").put("id", "Smennost/jednoSm");
    a.putObject("typMzdy").put("id", "TypMzdy/mesic");
    a.putObject("profeseCzIsco").put("id", "CzIsco/21111");
    a.putArray("pracovnePravniVztahy").addObject().put("id", "PracovnepravniVztah/plny");
    a.putNull("pozadovanaJazykovaZnalost");
    if (ico != null) {
      a.putObject("zamestnavatel").put("ico", ico).put("nazev", name);
    }
    ObjectNode contact = a.putObject("prvniKontaktSeZamestnavatelem");
    contact
        .putObject("komuSeHlasit")
        .put("email", "boss@zorbex.example")
        .put("telefon", "555010999");
    a.putObject("upresnujiciInformace").put("cs", "Plain description.");
    return a;
  }

  private static ObjectNode place(ObjectNode ad, String type) {
    ObjectNode loc = ad.putObject("mistoVykonuPrace");
    loc.putObject("typMistaVykonuPrace").put("id", "TypMistaVykonuPrace/" + type);
    loc.putNull("obec");
    loc.putNull("okresy");
    loc.putNull("adresaText");
    loc.putArray("pracoviste");
    return loc;
  }

  private static void workplace(ObjectNode loc, String obec, String street, String ruian) {
    ObjectNode p = ((ArrayNode) loc.get("pracoviste")).addObject();
    p.put("nazev", "Plant").put("email", "plant@zorbex.example").put("telefon", "555010888");
    ObjectNode a = p.putObject("adresa");
    a.putObject("obec").put("id", "Obec/" + obec);
    a.putObject("okres").put("id", "Okres/9001");
    a.putObject("kraj").put("id", "Kraj/90");
    a.put("kodAdresnihoMista", Long.parseLong(ruian));
    a.put("psc", "00000");
    a.putObject("ulice").put("nazev", street);
    a.put("cisloDomovni", 12);
    a.put("cisloOrientacni", "3a");
  }

  private void write(ObjectNode... ads) throws Exception {
    ArrayNode arr = JSON.createArrayNode();
    for (ObjectNode a : ads) {
      arr.add(a);
    }
    ObjectNode root = JSON.createObjectNode();
    root.set("polozky", arr);
    Files.writeString(mpsv, JSON.writeValueAsString(root), StandardCharsets.UTF_8);
  }

  private LoadStats load() throws Exception {
    return loader.load(mpsv, MODIFIED, res);
  }

  // ---------------------------------------------------------------- tests

  @Test
  void everyLocationKindAndTheMultiWorkplaceAd() throws Exception {
    var municipality = ad(1, "Welder", ZORBEX, "Zorbex Machines s.r.o.");
    ObjectNode l1 = place(municipality, "obec");
    l1.putObject("obec").put("id", "Obec/999999");

    var address = ad(2, "Fitter", ZORBEX, "Zorbex Machines s.r.o.");
    ObjectNode l2 = place(address, "adrprov");
    workplace(l2, "999999", "Gear Street", "11");
    workplace(l2, "999998", "Cog Lane", "22");
    workplace(l2, "999998", "Cog Lane", "22"); // exact duplicate: one workplace
    l2.putObject("obec").put("id", "Obec/999999"); // already among the addresses

    var district = ad(3, "Packer", ZORBEX, "Zorbex Machines s.r.o.");
    ObjectNode l3 = place(district, "okres");
    ArrayNode okresy = l3.putArray("okresy");
    okresy.addObject().put("id", "Okres/9001");
    okresy.addObject().put("id", "Okres/9002");

    var country = ad(4, "Driver", ZORBEX, "Zorbex Machines s.r.o.");
    place(country, "celaCR");

    var free = ad(5, "Guard", ZORBEX, "Zorbex Machines s.r.o.");
    ObjectNode l5 = place(free, "adrvolna");
    l5.put("adresaText", "Hall 7, Faketown, call 555 010 321");

    var unknown = ad(6, "Cleaner", ZORBEX, "Zorbex Machines s.r.o.");
    place(unknown, "neurceno");

    write(municipality, address, district, country, free, unknown);
    LoadStats st = load();

    assertThat(st.adsNew).isEqualTo(6);
    assertThat(st.rejectedTotal()).isZero();
    assertThat(kind("1")).isEqualTo("municipality");
    assertThat(kind("2")).isEqualTo("address");
    assertThat(kind("3")).isEqualTo("district");
    assertThat(kind("4")).isEqualTo("country");
    assertThat(kind("5")).isEqualTo("free_text");
    assertThat(kind("6")).isEqualTo("unknown");

    assertThat(count("select count(*) from job_ad_location where ad_id = " + adId("1")))
        .isEqualTo(1);
    // two distinct workplaces, the duplicate and the top-level obec collapse
    assertThat(count("select count(*) from job_ad_location where ad_id = " + adId("2")))
        .isEqualTo(2);
    assertThat(
            scalar(
                "select string_agg(municipality_code || ':' || in_area || ':' || region_code ||"
                    + " ':' || ruian_address_code, ',' order by ord) from job_ad_location where"
                    + " ad_id = "
                    + adId("2")))
        .isEqualTo("999999:true:90:11,999998:false:90:22");
    assertThat(
            scalar(
                "select address_text from job_ad_location where ad_id = "
                    + adId("2")
                    + " and ord = 0"))
        .isEqualTo("Gear Street 12/3a");
    assertThat(
            count(
                "select count(*) from job_ad_location where ad_id = "
                    + adId("3")
                    + " and district_code in ('9001','9002') and municipality_code is null"))
        .isEqualTo(2);
    assertThat(count("select count(*) from job_ad_location where ad_id = " + adId("4"))).isZero();
    // free text keeps the address but not the phone number
    assertThat(scalar("select address_text from job_ad_location where ad_id = " + adId("5")))
        .contains("Hall 7")
        .doesNotContain("555");
  }

  @Test
  void wageChecksAreCountedNotCoerced() throws Exception {
    var ok = ad(10, "Cook", ZORBEX, "Zorbex Machines s.r.o.");
    ok.put("mesicniMzdaDo", 35000);
    var hourly = ad(11, "Courier", ZORBEX, "Zorbex Machines s.r.o.");
    hourly.put("mesicniMzdaOd", 148.3);
    ((ObjectNode) hourly.get("typMzdy")).put("id", "TypMzdy/hod");
    var inverted = ad(12, "Baker", ZORBEX, "Zorbex Machines s.r.o.");
    inverted.put("mesicniMzdaDo", 20000);
    var noPlaces = ad(13, "Painter", ZORBEX, "Zorbex Machines s.r.o.");
    noPlaces.put("pocetMist", 0);
    var badUnit = ad(14, "Tailor", ZORBEX, "Zorbex Machines s.r.o.");
    ((ObjectNode) badUnit.get("typMzdy")).put("id", "TypMzdy/rok");
    var noTitle = ad(15, "x", ZORBEX, "Zorbex Machines s.r.o.");
    noTitle.putObject("pozadovanaProfese").putNull("cs");
    var badIsco = ad(16, "Clerk", ZORBEX, "Zorbex Machines s.r.o.");
    ((ObjectNode) badIsco.get("profeseCzIsco")).put("id", "CzIsco/123456");
    write(ok, hourly, inverted, noPlaces, badUnit, noTitle, badIsco);

    LoadStats st = load();

    assertThat(st.adsNew).isEqualTo(2);
    assertThat(st.rejected)
        .containsEntry("job_ad_wage_range", 1L)
        .containsEntry("job_ad_places_count_check", 1L)
        .containsEntry("job_ad_wage_unit_check", 1L)
        .containsEntry("job_ad_cz_isco_check", 1L);
    assertThat(st.rejected.keySet()).anyMatch(k -> k.contains("not-null") || k.contains("null"));
    assertThat(st.rejectedExamples.get("job_ad_wage_range")).containsExactly("12");
    assertThat(st.rejectedTotal()).isEqualTo(5);
    assertThat(st.fractionalWages).isEqualTo(1);
    assertThat(scalar("select wage_from::text from job_ad where source_ad_id = '11'"))
        .isEqualTo("148.30");
    assertThat(scalar("select wage_unit from job_ad where source_ad_id = '11'")).isEqualTo("hour");
    assertThat(scalar("select wage_unit || wage_to from job_ad where source_ad_id = '10'"))
        .isEqualTo("month35000.00");
    assertThat(count("select count(*) from job_ad where source_ad_id in ('12','13','14','15')"))
        .isZero();
    // a rejected ad leaves no job behind
    assertThat(count("select count(*) from job")).isEqualTo(2);
  }

  @Test
  void privacyScrub() throws Exception {
    var a = ad(20, "Secretary", ZORBEX, "Zorbex Machines s.r.o.");
    ObjectNode loc = place(a, "adrprov");
    workplace(loc, "999999", "Gear Street", "11");
    a.putObject("upresnujiciInformace")
        .put(
            "cs",
            "Great team.\nKontakt: Jane Doe\nPrvní kontakt písemně\nTel. 555 010 777\n"
                + "E-mail: jane@zorbex.example\nPište na jane@zorbex.example nebo volejte"
                + " +420 555 010 778.\nPlat podle dohody.");
    a.putArray("vyhodyVolnehoMista").addObject().put("popis", "write hr@zorbex.example");
    write(a);

    load();

    String desc = scalar("select description from job_ad where source_ad_id = '20'");
    assertThat(desc)
        .contains("Great team.")
        .contains("Plat podle dohody.")
        .doesNotContain("@")
        .doesNotContain("555")
        .doesNotContain("Jane")
        .doesNotContain("kontakt");
    String raw = scalar("select raw::text from job_ad where source_ad_id = '20'");
    assertThat(raw)
        .doesNotContain("prvniKontakt")
        .doesNotContain("@")
        .doesNotContain("555010")
        .doesNotContain("\"email\"")
        .doesNotContain("\"telefon\"")
        .contains("Great team.");
  }

  @Test
  void jobsAreMergedByEmployerTitleAndMunicipality() throws Exception {
    var a = ad(30, "Operátor/ka", ZORBEX, "Zorbex Machines s.r.o.");
    workplace(place(a, "adrprov"), "999999", "Gear Street", "11");
    var b = ad(31, "OPERATOR (ka)", ZORBEX, "Zorbex Machines s.r.o.");
    workplace(place(b, "adrprov"), "999999", "Other Street", "12");
    var otherTown = ad(32, "Operátor", ZORBEX, "Zorbex Machines s.r.o.");
    workplace(place(otherTown, "adrprov"), "999998", "Cog Lane", "22");
    var nobody = ad(33, "Operátor", null, null);
    workplace(place(nobody, "adrprov"), "999999", "Gear Street", "11");
    write(a, b, otherTown, nobody);

    LoadStats st = load();

    assertThat(st.adsNew).isEqualTo(4);
    assertThat(count("select count(*) from job")).isEqualTo(3);
    assertThat(
            scalar(
                "select j.merge_key from job j join job_ad a on a.job_id = j.id"
                    + " where a.source_ad_id = '30'"))
        .isEqualTo(ZORBEX + "|operator|999999");
    assertThat(adJob("30")).isEqualTo(adJob("31"));
    assertThat(adJob("30")).isNotEqualTo(adJob("32"));
    assertThat(
            scalar(
                "select j.merge_key from job j join job_ad a on a.job_id = j.id"
                    + " where a.source_ad_id = '33'"))
        .isEqualTo("x:33|operator|999999"); // no IČO and no employer name: the key stays unique
    assertThat(st.adsWithoutEmployerIco).isEqualTo(1);
  }

  @Test
  void secondLoadChangesNothing_andAChangedAdIsCounted() throws Exception {
    var a = ad(40, "Welder", ZORBEX, "Zorbex Machines s.r.o.");
    workplace(place(a, "adrprov"), "999999", "Gear Street", "11");
    var b = ad(41, "Fitter", ZORBEX, "Zorbex Machines s.r.o.");
    workplace(place(b, "adrprov"), "999998", "Cog Lane", "22");
    write(a, b);

    LoadStats first = load();
    assertThat(first.adsNew).isEqualTo(2);
    long hashes = count("select count(distinct content_hash) from job_ad");
    assertThat(hashes).isEqualTo(2);

    LoadStats second = load();
    assertThat(second.adsSeen).isEqualTo(2);
    assertThat(second.adsNew).isZero();
    assertThat(second.adsChanged).isZero();
    assertThat(second.adsUnchanged).isEqualTo(2);
    assertThat(second.adsClosed).isZero();
    assertThat(count("select count(*) from job_ad")).isEqualTo(2);
    assertThat(count("select count(*) from job")).isEqualTo(2);
    assertThat(count("select count(*) from job_ad_location")).isEqualTo(2);
    assertThat(count("select count(*) from crawl_run where status = 'ok'")).isEqualTo(2);
    assertThat(count("select count(*) from job_ad where last_seen_run = first_seen_run")).isZero();

    // one ad edited, one ad vanished
    b.putObject("upresnujiciInformace").put("cs", "Changed text.");
    write(b);
    LoadStats third = load();
    assertThat(third.adsNew).isZero();
    assertThat(third.adsChanged).isEqualTo(1);
    assertThat(third.adsClosed).isEqualTo(1);
    assertThat(scalar("select description from job_ad where source_ad_id = '41'"))
        .isEqualTo("Changed text.");
    assertThat(
            scalar(
                "select status from job j join job_ad a on a.job_id = j.id"
                    + " where a.source_ad_id = '40'"))
        .isEqualTo("closed");
    assertThat(count("select count(*) from job_ad where closed_at is not null")).isEqualTo(1);
    assertThat(count("select count(*) from job_ad_location where ad_id = " + adId("41")))
        .isEqualTo(1);
  }

  @Test
  void unknownEmployerIsAddedFromResAndUnresolvableOnesAreRejected() throws Exception {
    var known = ad(50, "Welder", ZORBEX, "Zorbex Machines s.r.o.");
    var fromRes = ad(51, "Welder", QUILLON, "Quillon Works s.r.o.");
    var ghost = ad(52, "Welder", GHOST, "Ghost Ltd");
    var malformed = ad(53, "Welder", "1234", "Short Ltd");
    write(known, fromRes, ghost, malformed);

    LoadStats st = load();

    assertThat(st.employersAdded).isEqualTo(1);
    assertThat(st.adsNew).isEqualTo(2);
    assertThat(scalar("select origin from company where ico = '" + ZORBEX + "'"))
        .isEqualTo("area_list");
    assertThat(scalar("select origin || ':' || name from company where ico = '" + QUILLON + "'"))
        .isEqualTo("job_ad_employer:Quillon Works s.r.o.");
    assertThat(st.rejected).containsKey("job_employer_ico_fkey");
    assertThat(st.rejectedExamples.get("job_employer_ico_fkey")).contains("52", "53");
    assertThat(st.adsEmployerNotInRes).isEqualTo(1);
    assertThat(st.missingIcos).containsExactly(GHOST);
    assertThat(st.adsWithMalformedIco).isEqualTo(1);
    // a later load of the same file does not re-add or change the employer
    assertThat(load().employersAdded).isZero();
  }

  private void writeLanguageAds() throws Exception {
    var title = ad(60, "Obchodník, volapükisch vítán", ZORBEX, "Zorbex Machines s.r.o.");
    var desc = ad(61, "Buyer", ZORBEX, "Zorbex Machines s.r.o.");
    desc.putObject("upresnujiciInformace").put("cs", "Znalost VOLAPUK výhodou");
    var lang = ad(62, "Planner", ZORBEX, "Zorbex Machines s.r.o.");
    lang.putArray("pozadovanaJazykovaZnalost")
        .addObject()
        .put("popis", "good")
        .putObject("jazyk")
        .put("id", "Jazyk/volJ");
    var none = ad(63, "Painter", ZORBEX, "Zorbex Machines s.r.o.");
    write(title, desc, lang, none);
  }

  @Test
  void languageMatchFillsTierOnly() throws Exception {
    writeLanguageAds();

    load();

    assertThat(count("select count(*) from job_score where mentions_language and tier = 1"))
        .isEqualTo(3);
    assertThat(count("select count(*) from job_score where not mentions_language and tier = 9"))
        .isEqualTo(1);
    assertThat(scalar("select languages::text from job_ad where source_ad_id = '62'"))
        .contains("Jazyk/volJ");
  }

  @Test
  void languageDetectionIsOffWhenBothKeysAreEmpty() throws Exception {
    loader = new JobModelLoader(ds, new Area(Set.of("999999")), LanguageMatch.of("", " "));
    writeLanguageAds();

    load();

    assertThat(LanguageMatch.of(null, "").enabled()).isFalse();
    assertThat(count("select count(*) from job_score where mentions_language")).isZero();
    assertThat(count("select count(*) from job_score where tier = 9")).isEqualTo(4);
  }

  @Test
  void scorerVersion2SetsRoleFlagsAndTiers_andV4RowsAreFilled() throws Exception {
    var config =
        new ScoringConfig(
            List.of("asistent", "junior"),
            List.of("inženýr"),
            List.of("junior", "absolvent", "bez praxe"),
            List.of("33", "24"),
            List.of("21"),
            List.of("52"));
    loader =
        new JobModelLoader(
            ds,
            new Area(Set.of("999999"), Map.of("999999", "Testov")),
            LanguageMatch.of("volapük\\w*|volapuk", "volJ"),
            config);
    var plain = inArea(ad(80, "Asistent obchodu", ZORBEX, "Zorbex Machines s.r.o.", "99999"));
    var byCode = inArea(ad(81, "Asistent a inženýr", ZORBEX, "Zorbex Machines s.r.o.", "33431"));
    var technical = inArea(ad(82, "Konstruktér", ZORBEX, "Zorbex Machines s.r.o.", "21111"));
    var accountant = inArea(ad(83, "Účetní", ZORBEX, "Zorbex Machines s.r.o.", "33111"));
    var lang =
        inArea(ad(84, "Obchodník, volapükisch vítán", ZORBEX, "Zorbex Machines s.r.o.", "21111"));
    var junior = inArea(ad(85, "Absolvent bez praxe", ZORBEX, "Zorbex Machines s.r.o.", "99999"));
    var manual = inArea(ad(86, "Asistent kuchyně", ZORBEX, "Zorbex Machines s.r.o.", "52111"));
    var manualLang =
        inArea(ad(87, "Pomocník, volapükisch vítán", ZORBEX, "Zorbex Machines s.r.o.", "52111"));
    write(plain, byCode, technical, accountant, lang, junior, manual, manualLang);

    load();

    assertThat(score("80"))
        .isEqualTo("v2 rule=1 office=true tech=false manual=false junior=false tier=3");
    assertThat(score("81"))
        .isEqualTo("v2 rule=0 office=true tech=false manual=false junior=false tier=3");
    assertThat(score("82"))
        .isEqualTo("v2 rule=0 office=false tech=true manual=false junior=false tier=9");
    assertThat(score("83"))
        .isEqualTo("v2 rule=0 office=true tech=false manual=false junior=false tier=3");
    assertThat(score("84"))
        .isEqualTo("v2 rule=0 office=false tech=true manual=false junior=false tier=1");
    assertThat(score("86"))
        .isEqualTo("v2 rule=1 office=true tech=false manual=true junior=false tier=9");
    assertThat(score("87"))
        .isEqualTo("v2 rule=0 office=false tech=false manual=true junior=false tier=1");
    assertThat(score("85"))
        .isEqualTo("v2 rule=0 office=false tech=false manual=false junior=true tier=9");

    assertThat(scalar("select name || ':' || in_area from municipality where code = '999999'"))
        .isEqualTo("Testov:true");
    assertThat(count("select count(*) from job_ad where mentions_language is null")).isZero();
    assertThat(scalar("select mentions_language from job_ad where source_ad_id = '84'"))
        .isEqualTo("t");
    assertThat(count("select count(*) from job_list")).isEqualTo(8);

    // a load of the same file changes nothing, and a missing language flag is refilled quietly
    sql("update job_ad set mentions_language = null");
    LoadStats again = load();
    assertThat(again.adsChanged).isZero();
    assertThat(again.adsNew).isZero();
    assertThat(count("select count(*) from job_ad where mentions_language is null")).isZero();
    assertThat(score("84"))
        .isEqualTo("v2 rule=0 office=false tech=true manual=false junior=false tier=1");
  }

  @Test
  void languageFlagsAreRecomputedWithTheCurrentRuleOnEveryLoad() throws Exception {
    var x = ad(100, "Konzultant volapük", ZORBEX, "Zorbex Machines s.r.o.");
    var y = ad(101, "Konzultant esperanto", ZORBEX, "Zorbex Machines s.r.o.");
    write(x, y);
    load(); // setUp's rule: volapük
    assertThat(flags()).isEqualTo("100=t:1,101=f:9");
    String hashes = scalar("select string_agg(content_hash, ',' order by id) from job_ad");

    loader =
        new JobModelLoader(ds, new Area(Set.of("999999")), LanguageMatch.of("esperant\\w*", ""));
    LoadStats again = load();

    assertThat(again.adsChanged).isZero();
    assertThat(again.adsNew).isZero();
    assertThat(flags()).isEqualTo("100=f:9,101=t:1");
    assertThat(scalar("select string_agg(content_hash, ',' order by id) from job_ad"))
        .isEqualTo(hashes);

    // switching the rule off clears every flag
    loader = new JobModelLoader(ds, new Area(Set.of("999999")), LanguageMatch.off());
    load();
    assertThat(flags()).isEqualTo("100=f:9,101=f:9");
  }

  private String flags() throws SQLException {
    return scalar(
        "select string_agg(a.source_ad_id || '=' || substr(a.mentions_language::text, 1, 1)"
            + " || ':' || s.tier, ',' order by a.source_ad_id) from job_ad a"
            + " join job_score s on s.job_id = a.job_id");
  }

  @Test
  void migrationV4CreatesReviewTableWithItsConstraint() throws Exception {
    write(inArea(ad(90, "Clerk", ZORBEX, "Zorbex Machines s.r.o.", "33111")));
    load();
    String job = adJob("90");
    sql("insert into job_review (job_id, state, note) values (" + job + ", 'saved', 'x')");
    assertThat(scalar("select state from job_review where job_id = " + job)).isEqualTo("saved");
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> sql("update job_review set state = 'bogus' where job_id = " + job))
        .isInstanceOf(SQLException.class);
    sql("update job_review set state = null where job_id = " + job);
    assertThat(scalar("select review_state from job_list where job_id = " + job)).isNull();
    // no configured name: the code stands in
    assertThat(scalar("select town_name from job_list where job_id = " + job)).isEqualTo("999999");
  }

  private String score(String portalId) throws SQLException {
    return scalar(
        "select 'v' || scorer_version || ' rule=' || rule_score || ' office=' || office_role"
            + " || ' tech=' || technical || ' manual=' || manual || ' junior=' || junior || ' tier=' || tier"
            + " from job_score where job_id = "
            + adJob(portalId));
  }

  private static ObjectNode inArea(ObjectNode ad) {
    ObjectNode loc = place(ad, "adrprov");
    workplace(loc, "999999", "Gear Street", "11");
    return ad;
  }

  private static ObjectNode ad(long id, String title, String ico, String name, String isco) {
    ObjectNode a = ad(id, title, ico, name);
    a.putObject("profeseCzIsco").put("id", "CzIsco/" + isco);
    return a;
  }

  @Test
  void sourceLookupAndCrawlRunAreRecorded() throws Exception {
    write(ad(70, "Welder", ZORBEX, "Zorbex Machines s.r.o."));
    LoadStats st = load();
    assertThat(scalar("select string_agg(code || ':' || kind, ',' order by code) from source"))
        .isEqualTo(
            "careers_page:careers_page,dobraprace:job_board,easyprace:job_board,"
                + "jenprace:job_board,mpsv:open_data");
    assertThat(
            scalar(
                "select status || ':' || ads_seen || ':' || ads_new || ':' || http_requests"
                    + " from crawl_run where id = "
                    + st.runId))
        .isEqualTo("ok:1:1:0");
    assertThat(
            scalar(
                "select source_last_modified at time zone 'utc' from crawl_run where id = "
                    + st.runId))
        .startsWith("2026-12-17 22:09:32");
  }

  // ---------------------------------------------------------------- jdbc

  private String kind(String portalId) throws SQLException {
    return scalar("select location_kind from job_ad where source_ad_id = '" + portalId + "'");
  }

  private String adId(String portalId) throws SQLException {
    return scalar("select id from job_ad where source_ad_id = '" + portalId + "'");
  }

  private String adJob(String portalId) throws SQLException {
    return scalar("select job_id from job_ad where source_ad_id = '" + portalId + "'");
  }

  private long count(String sql) throws SQLException {
    return Long.parseLong(scalar(sql));
  }

  private String scalar(String sql) throws SQLException {
    List<String> out = new ArrayList<>();
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      while (rs.next()) {
        out.add(rs.getString(1));
      }
    }
    return out.isEmpty() ? null : out.get(0);
  }

  private void sql(String sql) throws SQLException {
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement()) {
      st.execute(sql);
    }
  }
}
