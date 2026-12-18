package cz.jobsearcher.boards.jenprace;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardContext;
import cz.jobsearcher.boards.BoardLocation;
import cz.jobsearcher.boards.BoardReadResult;
import cz.jobsearcher.boards.BoardReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;
import org.junit.jupiter.api.Test;

class JenpraceReaderTest {

  private static final String LISTING = "https://www.jenprace.cz/nabidky/vzorovy-kraj?page={page}";
  private static final String P1 = LISTING.replace("{page}", "1");
  private static final String P2 = LISTING.replace("{page}", "2");
  private static final String P3 = LISTING.replace("{page}", "3");
  private static final String AAA = "https://www.jenprace.cz/nabidka/aaa111/ridic-ka-vzorovy";
  private static final String BBB = "https://www.jenprace.cz/nabidka/bbb222/skladnik-ica";
  private static final String CCC = "https://www.jenprace.cz/nabidka/ccc333/uklid-vzorovice";
  private static final String FFF = "https://www.jenprace.cz/nabidka/fff666/pomocny-pracovnik";

  /** Page 3 is what the site really does past the end: it serves the last page again. */
  private static FakeFetcher site() {
    return new FakeFetcher()
        .fixture(P1, "listing-p1.html")
        .fixture(P2, "listing-p2.html")
        .fixture(P3, "listing-p2.html")
        .fixture(AAA, "detail-aaa111.html")
        .fixture(BBB, "detail-bbb222.html")
        .fixture(CCC, "detail-ccc333.html")
        .fixture(FFF, "detail-fff666.html");
  }

  private static BoardContext ctx(FakeFetcher f, int maxPages, int maxDetails, Set<String> known) {
    return new BoardContext(
        f,
        List.of(LISTING),
        maxPages,
        maxDetails,
        known,
        s -> s.startsWith("Testov") || s.startsWith("Vzorovice"));
  }

  private static BoardAd ad(BoardReadResult r, String id) {
    return r.ads().stream().filter(a -> a.sourceAdId().equals(id)).findFirst().orElseThrow();
  }

  @Test
  void isRegisteredForServiceLoader() {
    assertThat(ServiceLoader.load(BoardReader.class))
        .anyMatch(r -> r instanceof JenpraceReader && r.sourceCode().equals("jenprace"));
  }

  @Test
  void readsListingsDeduplicatesAndFiltersByArea() throws Exception {
    FakeFetcher f = site();
    BoardReadResult r = new JenpraceReader().read(ctx(f, 10, 50, Set.of()));

    // ddd444 (another town) and eee555 (whole country) are out; aaa111 is listed twice.
    assertThat(r.seenIds()).containsExactlyInAnyOrder("aaa111", "bbb222", "ccc333", "fff666");
    assertThat(f.requested)
        .doesNotContain("https://www.jenprace.cz/nabidka/ddd444/recepcni-daleko");
    // Page 3 repeats page 2 without a new id: the natural end.
    assertThat(r.listingRequests()).isEqualTo(3);
    assertThat(r.completeSweep()).isTrue();
  }

  @Test
  void passesLocalityWithTownPartAsTownDash() throws Exception {
    List<String> asked = new java.util.ArrayList<>();
    FakeFetcher f = site();
    BoardContext c =
        new BoardContext(
            f,
            List.of(LISTING),
            10,
            0,
            Set.of(),
            s -> {
              asked.add(s);
              return false;
            });
    new JenpraceReader().read(c);
    assertThat(asked).contains("Testov - Střed", "Testov", "Vzorovice");
  }

  @Test
  void doesNotFetchKnownIds() throws Exception {
    FakeFetcher f = site();
    BoardReadResult r = new JenpraceReader().read(ctx(f, 10, 50, Set.of("aaa111", "bbb222")));

    assertThat(r.seenIds()).contains("aaa111", "bbb222");
    assertThat(f.requested).doesNotContain(AAA, BBB).contains(CCC);
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("ccc333");
    assertThat(r.detailRequests()).isEqualTo(2); // ccc333 and fff666
  }

  @Test
  void capsDetailFetchesButStillSeesAllIds() throws Exception {
    FakeFetcher f = site();
    BoardReadResult r = new JenpraceReader().read(ctx(f, 10, 2, Set.of()));

    assertThat(r.detailRequests()).isEqualTo(2);
    assertThat(r.ads()).hasSize(2);
    assertThat(r.seenIds()).hasSize(4);
    assertThat(r.completeSweep()).isTrue();
  }

  @Test
  void mapsDetailFields() throws Exception {
    BoardReadResult r = new JenpraceReader().read(ctx(site(), 10, 50, Set.of()));
    BoardAd a = ad(r, "aaa111");

    assertThat(a.url()).isEqualTo(AAA);
    assertThat(a.title()).isEqualTo("Řidič/ka vzorového vozidla");
    assertThat(a.employerName()).isEqualTo("Vzorová firma s.r.o.");
    assertThat(a.employerIco()).isEqualTo("12345679");
    assertThat(a.wageFrom()).isEqualByComparingTo(new BigDecimal("30000"));
    assertThat(a.wageTo()).isEqualByComparingTo(new BigDecimal("40000"));
    assertThat(a.wageUnit()).isEqualTo("month");
    assertThat(a.employmentTypes()).containsExactly("plný úvazek", "zkrácený úvazek");
    assertThat(a.postedAt()).isEqualTo(LocalDate.of(2026, 12, 17));
    assertThat(a.validUntil()).isEqualTo(LocalDate.of(2027, 1, 16));
    assertThat(a.locations()).containsExactly(new BoardLocation("Testov", "10000", null));
    assertThat(a.description())
        .startsWith("O nás\n\nJsme vzorová firma.\n\nHledáme posilu do týmu.")
        .contains("Co nabízíme\n\n")
        .contains("- Pevnou mzdu.\n- Pět týdnů dovolené.")
        .doesNotContain("<")
        .doesNotContain(" ");
  }

  @Test
  void mapsHourlyWageMissingIcoStreetAndPlaceholderExpiry() throws Exception {
    BoardReadResult r = new JenpraceReader().read(ctx(site(), 10, 50, Set.of()));
    BoardAd a = ad(r, "bbb222");

    assertThat(a.employerIco()).isNull();
    assertThat(a.wageUnit()).isEqualTo("hour");
    assertThat(a.wageFrom()).isEqualByComparingTo("180");
    assertThat(a.wageTo()).isEqualByComparingTo("220");
    assertThat(a.validUntil()).isNull();
    assertThat(a.employmentTypes()).containsExactly("plný úvazek");
    assertThat(a.locations())
        .containsExactly(new BoardLocation("Testov - Střed", "10001", "Ukázková 3"));
  }

  @Test
  void usesListingTownPartAndReadsLocationArrays() throws Exception {
    BoardReadResult r = new JenpraceReader().read(ctx(site(), 10, 50, Set.of()));
    BoardAd c = ad(r, "ccc333");

    assertThat(c.wageFrom()).isNull();
    assertThat(c.wageUnit()).isNull();
    assertThat(c.locations())
        .containsExactly(
            new BoardLocation("Vzorovice", "20000", null),
            new BoardLocation("Testov", "10002", null));
  }

  @Test
  void keepsContactDataOutOfDescriptionAndRaw() throws Exception {
    BoardReadResult r = new JenpraceReader().read(ctx(site(), 10, 50, Set.of()));
    BoardAd a = ad(r, "aaa111");

    String all = a.description() + a.raw();
    assertThat(all).doesNotContain("Jan Vzorný").doesNotContain("Vzorný");
    assertThat(all).doesNotContain("456").doesNotContain("i0").doesNotContain("777123456");
    assertThat(a.raw().path("jsonLd").path("title").asString()).isEqualTo(a.title());
    assertThat(a.raw().path("listing").path("id").asString()).isEqualTo("aaa111");
    assertThat(a.raw().path("listing").path("locality").asString()).isEqualTo("Testov");
  }

  @Test
  void goneDetailsGoToGoneIds() throws Exception {
    FakeFetcher f = site().status(AAA, 410, "not-found.html").status(BBB, 404, "not-found.html");
    BoardReadResult r = new JenpraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.goneIds()).containsExactlyInAnyOrder("aaa111", "bbb222");
    assertThat(r.seenIds()).containsExactlyInAnyOrder("ccc333", "fff666");
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("ccc333");
    assertThat(r.completeSweep()).isTrue();
  }

  @Test
  void unparseableDetailIsSkippedWithWarning() throws Exception {
    BoardReadResult r = new JenpraceReader().read(ctx(site(), 10, 50, Set.of()));

    assertThat(r.ads()).extracting(BoardAd::sourceAdId).doesNotContain("fff666");
    assertThat(r.warnings()).anyMatch(w -> w.contains("fff666"));
    assertThat(r.seenIds()).contains("fff666");
  }

  @Test
  void pageLimitMakesTheSweepIncomplete() throws Exception {
    BoardReadResult r = new JenpraceReader().read(ctx(site(), 1, 50, Set.of()));

    assertThat(r.listingRequests()).isEqualTo(1);
    assertThat(r.completeSweep()).isFalse();
    assertThat(r.seenIds()).containsExactlyInAnyOrder("aaa111", "bbb222", "ccc333");
    assertThat(r.warnings()).isNotEmpty();
  }

  @Test
  void emptyListingPageEndsTheSweepNaturally() throws Exception {
    FakeFetcher f = site().fixture(P3, "not-found.html"); // a page with no article at all
    BoardReadResult r = new JenpraceReader().read(ctx(f, 3, 50, Set.of()));

    assertThat(r.completeSweep()).isTrue();
    assertThat(r.listingRequests()).isEqualTo(3);
  }

  @Test
  void fetchExceptionInListingStopsWithWarning() throws Exception {
    FakeFetcher f = site().refuse(P2, "429 from host");
    BoardReadResult r = new JenpraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.completeSweep()).isFalse();
    assertThat(r.warnings()).anyMatch(w -> w.contains("429 from host"));
    assertThat(r.ads()).isEmpty();
    assertThat(r.detailRequests()).isZero();
    assertThat(r.seenIds()).containsExactlyInAnyOrder("aaa111", "bbb222", "ccc333");
  }

  @Test
  void fetchExceptionInDetailKeepsWhatWasRead() throws Exception {
    FakeFetcher f = site().refuse(BBB, "budget used up");
    BoardReadResult r = new JenpraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("aaa111");
    assertThat(r.completeSweep()).isFalse();
    assertThat(r.warnings()).anyMatch(w -> w.contains("budget used up"));
    assertThat(f.requested).doesNotContain(CCC);
  }

  @Test
  void listingErrorStatusMakesTheSweepIncomplete() throws IOException, InterruptedException {
    FakeFetcher f = site().status(P2, 500, null);
    BoardReadResult r = new JenpraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.completeSweep()).isFalse();
    assertThat(r.warnings()).anyMatch(w -> w.contains("500"));
  }
}
