package cz.jobsearcher.boards.easyprace;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardContext;
import cz.jobsearcher.boards.BoardFetchException;
import cz.jobsearcher.boards.BoardFetcher;
import cz.jobsearcher.boards.BoardLocation;
import cz.jobsearcher.boards.BoardReadResult;
import cz.jobsearcher.boards.BoardReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EasyPraceReaderTest {

  private static final String LISTING = "https://www.easy-prace.cz/testov/strana/{page}";
  private static final String SITEMAP =
      "https://www.easy-prace.cz/data/sitemap/easyprace-aktivni-easy.xml";
  private static final String D1 =
      "https://www.easy-prace.cz/nabidka/operator-ka-vyroby-testov/700001";
  private static final String D2 = "https://www.easy-prace.cz/nabidka/recepcni-testov-stred/700002";
  private static final String D4 = "https://www.easy-prace.cz/nabidka/skladnik-vzorovice/700004";
  private static final String D5 = "https://www.easy-prace.cz/nabidka/uklizec-testov/700005";
  private static final String D7 = "https://www.easy-prace.cz/nabidka/mechanik-testov/700007";

  private FakeFetcher fetcher;

  @BeforeEach
  void setUp() {
    fetcher = new FakeFetcher();
    fetcher.put("https://www.easy-prace.cz/testov/strana/1", 200, fixture("listing-p1.html"));
    fetcher.put("https://www.easy-prace.cz/testov/strana/2", 200, fixture("listing-p2.html"));
    fetcher.put("https://www.easy-prace.cz/testov/strana/3", 200, fixture("listing-p3.html"));
    fetcher.put(SITEMAP, 200, fixture("sitemap-active.xml"));
    fetcher.put(D1, 200, fixture("detail-700001.html"));
    fetcher.put(D2, 200, fixture("detail-700002.html"));
    fetcher.put(D4, 200, fixture("detail-700004.html"));
  }

  private BoardContext ctx(int maxPages, int maxDetails, Set<String> known) {
    return new BoardContext(
        fetcher,
        List.of(LISTING),
        maxPages,
        maxDetails,
        known,
        s -> s.startsWith("Testov") || s.startsWith("Vzorovice"));
  }

  private BoardReadResult read(int maxPages, int maxDetails, Set<String> known) throws Exception {
    return new EasyPraceReader().read(ctx(maxPages, maxDetails, known));
  }

  @Test
  void isRegisteredAsService() {
    List<String> codes = new ArrayList<>();
    for (BoardReader r : ServiceLoader.load(BoardReader.class)) {
      codes.add(r.sourceCode());
    }
    assertThat(codes).contains("easyprace");
  }

  @Test
  void stopsWhenAPageAfterTheFirstHasNothingNew() throws Exception {
    BoardReadResult r = read(5, 10, Set.of("700004", "700005", "700008", "700099"));

    assertThat(fetcher.requests)
        .containsExactly(
            "https://www.easy-prace.cz/testov/strana/1",
            "https://www.easy-prace.cz/testov/strana/2",
            SITEMAP,
            D1,
            D2);
    assertThat(r.listingRequests()).isEqualTo(3);
    assertThat(r.detailRequests()).isEqualTo(2);
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("700001", "700002");
  }

  @Test
  void keepsPagingWhileNewInAreaAdsAppear() throws Exception {
    fetcher.put(D5, 200, fixture("detail-700004.html"));
    fetcher.put(D7, 200, fixture("detail-700004.html"));

    BoardReadResult r = read(5, 10, Set.of("700004"));

    assertThat(fetcher.requests)
        .contains(
            "https://www.easy-prace.cz/testov/strana/3",
            "https://www.easy-prace.cz/testov/strana/4");
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).contains("700005", "700007");
  }

  @Test
  void respectsMaxListingPages() throws Exception {
    BoardReadResult r = read(1, 0, Set.of());

    assertThat(fetcher.requests)
        .containsExactly("https://www.easy-prace.cz/testov/strana/1", SITEMAP);
    assertThat(r.listingRequests()).isEqualTo(2);
  }

  @Test
  void filtersByAreaAndSkipsLabourOfficeRepostsAndKnownAds() throws Exception {
    BoardReadResult r = read(1, 10, Set.of("700004"));

    // 700003 is out of the area; 1500001 is a /volne-misto/ re-post; 700004 is known
    assertThat(r.seenIds()).containsExactlyInAnyOrder("700001", "700002", "700004");
    assertThat(fetcher.requests).doesNotContain(D4);
    assertThat(fetcher.requests).noneMatch(u -> u.contains("700003") || u.contains("1500001"));
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("700001", "700002");
  }

  @Test
  void sitemapDecidesLivenessOfKnownAds() throws Exception {
    BoardReadResult r = read(1, 10, Set.of("700004", "700008", "700099"));

    // 700008 is only in the sitemap, 700099 is in neither
    assertThat(r.seenIds()).contains("700008", "700004").doesNotContain("700099");
    assertThat(r.completeSweep()).isTrue();
  }

  @Test
  void noCompleteSweepWhenSitemapFails() throws Exception {
    fetcher.put(SITEMAP, 500, "");

    BoardReadResult r = read(1, 10, Set.of("700004", "700008"));

    assertThat(r.completeSweep()).isFalse();
    assertThat(r.seenIds()).doesNotContain("700008");
    assertThat(r.warnings()).anyMatch(w -> w.contains("sitemap"));
    assertThat(r.ads()).hasSize(2);
  }

  @Test
  void noCompleteSweepWhenSitemapIsTruncatedOrOversized() throws Exception {
    String xml = fixture("sitemap-active.xml");
    fetcher.put(SITEMAP, 200, xml.substring(0, xml.length() - 20));
    assertThat(read(1, 0, Set.of("700008")).completeSweep()).isFalse();

    fetcher.put(SITEMAP, 200, xml + " ".repeat(EasyPraceReader.MAX_SITEMAP_CHARS));
    BoardReadResult r = read(1, 0, Set.of("700008"));
    assertThat(r.completeSweep()).isFalse();
    assertThat(r.warnings()).anyMatch(w -> w.contains("larger"));
  }

  @Test
  void capsDetailRequests() throws Exception {
    BoardReadResult r = read(1, 1, Set.of());

    assertThat(r.detailRequests()).isEqualTo(1);
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("700001");
    // ads waiting for the next run are still seen
    assertThat(r.seenIds()).contains("700002");
  }

  @Test
  void mapsDetailWithSeveralLocationsAndMonthlyWage() throws Exception {
    BoardAd ad = read(1, 10, Set.of("700004")).ads().get(0);

    assertThat(ad.url()).isEqualTo(D1);
    assertThat(ad.title()).isEqualTo("Operátor/ka výroby – testovací bonus");
    assertThat(ad.employerName()).isEqualTo("Vzorová Agentura s.r.o.");
    assertThat(ad.employerIco()).isNull();
    assertThat(ad.locations())
        .containsExactly(
            new BoardLocation("Testov", null, null),
            new BoardLocation("Testov - Střed", null, null),
            new BoardLocation("Vzorovice", "12345", "Polní 12"));
    assertThat(ad.wageFrom()).isEqualByComparingTo(new BigDecimal("28000"));
    assertThat(ad.wageTo()).isEqualByComparingTo(new BigDecimal("33500"));
    assertThat(ad.wageUnit()).isEqualTo("month");
    assertThat(ad.employmentTypes()).containsExactly("plný úvazek");
    assertThat(ad.postedAt()).isEqualTo(LocalDate.of(2026, 12, 18));
    assertThat(ad.validUntil()).isEqualTo(LocalDate.of(2027, 1, 27));
    assertThat(ad.description())
        .contains("Popis pracovní nabídky\n\nHledáme pracovníka do testovací výroby.")
        .contains("- obsluha stroje")
        .contains("- kontrola kvality")
        .contains("Jiná sdělení");
  }

  @Test
  void mapsHourlyWageSingleLocationAndPlaceholderExpiry() throws Exception {
    BoardAd ad = read(1, 10, Set.of("700004")).ads().get(1);

    assertThat(ad.sourceAdId()).isEqualTo("700002");
    assertThat(ad.wageFrom()).isEqualByComparingTo("180");
    assertThat(ad.wageTo()).isEqualByComparingTo("220");
    assertThat(ad.wageUnit()).isEqualTo("hour");
    assertThat(ad.employmentTypes()).containsExactly("zkrácený úvazek", "dočasně");
    assertThat(ad.validUntil()).isNull();
    assertThat(ad.locations()).containsExactly(new BoardLocation("Testov", null, null));
    assertThat(ad.description()).isEqualTo("Přivítání hostů.\n\nPráce na směny.");
  }

  @Test
  void contactDataNeverReachesDescriptionOrRaw() throws Exception {
    BoardAd ad = read(1, 10, Set.of("700004")).ads().get(0);

    String all = ad.description() + ad.raw();
    assertThat(all)
        .doesNotContain("Jana Vzorová")
        .doesNotContain("Kontaktní osoba")
        .doesNotContain("example.test")
        .doesNotContain("777 123 456")
        .doesNotContain("602 111 222")
        .doesNotContain("+420");
    assertThat(ad.description()).contains("Volejte");
    assertThat(ad.raw().path("jsonLd").has("description")).isFalse();
    assertThat(ad.raw().path("listing").path("employer").asString())
        .isEqualTo("Vzorová Agentura s.r.o.");
  }

  @Test
  void goneDetailsGoToGoneIds() throws Exception {
    fetcher.put(D1, 410, fixture("detail-gone.html"));
    fetcher.put(D2, 404, "");

    BoardReadResult r = read(1, 10, Set.of("700004"));

    assertThat(r.goneIds()).containsExactlyInAnyOrder("700001", "700002");
    assertThat(r.ads()).isEmpty();
    assertThat(r.seenIds()).doesNotContain("700001", "700002");
    assertThat(r.detailRequests()).isEqualTo(2);
  }

  @Test
  void anUnparsableDetailIsSkippedWithAWarning() throws Exception {
    fetcher.put(D1, 200, "<html><body>nic</body></html>");

    BoardReadResult r = read(1, 10, Set.of("700004"));

    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("700002");
    assertThat(r.warnings()).anyMatch(w -> w.contains("700001"));
  }

  @Test
  void fetchExceptionMidwayReturnsWhatWeHave() throws Exception {
    fetcher.fail(D2, new BoardFetchException("budget used up"));

    BoardReadResult r = read(1, 10, Set.of("700004", "700008"));

    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("700001");
    assertThat(r.completeSweep()).isFalse();
    assertThat(r.warnings()).anyMatch(w -> w.contains("budget used up"));
    assertThat(r.detailRequests()).isEqualTo(2);
    assertThat(r.listingRequests()).isEqualTo(2);
  }

  @Test
  void fetchExceptionInListingStopsEverything() throws Exception {
    fetcher.fail("https://www.easy-prace.cz/testov/strana/2", new BoardFetchException("blocked"));

    BoardReadResult r = read(3, 10, Set.of("700008"));

    assertThat(r.completeSweep()).isFalse();
    assertThat(r.ads()).isEmpty();
    assertThat(fetcher.requests)
        .containsExactly(
            "https://www.easy-prace.cz/testov/strana/1",
            "https://www.easy-prace.cz/testov/strana/2");
    assertThat(r.warnings()).anyMatch(w -> w.contains("blocked"));
  }

  private static String fixture(String name) {
    try (var in = EasyPraceReaderTest.class.getResourceAsStream("/easyprace/" + name)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Serves canned pages; unknown URLs answer 404. */
  private static final class FakeFetcher implements BoardFetcher {
    final List<String> requests = new ArrayList<>();
    private final Map<String, Page> pages = new HashMap<>();
    private final Map<String, BoardFetchException> failures = new HashMap<>();

    void put(String url, int status, String body) {
      pages.put(url, new Page(status, body));
    }

    void fail(String url, BoardFetchException e) {
      failures.put(url, e);
    }

    @Override
    public Page get(String url) throws BoardFetchException {
      requests.add(url);
      BoardFetchException e = failures.get(url);
      if (e != null) {
        throw e;
      }
      return pages.getOrDefault(url, new Page(404, ""));
    }
  }
}
