package cz.jobsearcher.boards.dobraprace;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.boards.BoardAd;
import cz.jobsearcher.boards.BoardContext;
import cz.jobsearcher.boards.BoardFetchException;
import cz.jobsearcher.boards.BoardFetcher;
import cz.jobsearcher.boards.BoardReadResult;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DobraPraceReaderTest {

  private static final String LISTING =
      "https://www.dobraprace.cz/nabidka-prace/testov/?list={page}";
  private static final String BASE = "https://www.dobraprace.cz/";

  private static String fixture(String name) {
    try (var in = DobraPraceReaderTest.class.getResourceAsStream("/dobraprace/" + name)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Serves canned pages by URL; an unknown URL is a 410, like the real board. */
  private static class FakeFetcher implements BoardFetcher {
    final Map<String, Page> pages = new HashMap<>();
    final List<String> requested = new ArrayList<>();
    String failOn;

    FakeFetcher serve(String url, int status, String body) {
      pages.put(url, new Page(status, body));
      return this;
    }

    @Override
    public Page get(String url) throws BoardFetchException {
      requested.add(url);
      if (url.equals(failOn)) {
        throw new BoardFetchException("refused " + url);
      }
      return pages.getOrDefault(url, new Page(410, ""));
    }
  }

  private static String listingUrl(int page) {
    return "https://www.dobraprace.cz/nabidka-prace/testov/?list=" + page;
  }

  private static String detailUrl(String id, String slug) {
    return BASE + id + "-" + slug + ".html";
  }

  private static FakeFetcher board() {
    return new FakeFetcher()
        .serve(listingUrl(1), 200, fixture("listing-p1.html"))
        .serve(listingUrl(2), 200, fixture("listing-p2.html"))
        .serve(listingUrl(3), 200, fixture("listing-p3-empty.html"))
        .serve(detailUrl("9000001", "testovaci-uklid"), 200, fixture("detail-9000001.html"))
        .serve(detailUrl("9000002", "testovaci-skladnik"), 200, fixture("detail-9000002.html"))
        .serve(detailUrl("9000003", "testovaci-operator"), 200, fixture("detail-9000001.html"))
        .serve(detailUrl("9000006", "testovaci-ridic"), 200, fixture("detail-9000002.html"));
  }

  private static BoardContext ctx(FakeFetcher f, int maxPages, int maxDetails, Set<String> known) {
    return new BoardContext(
        f,
        List.of(LISTING),
        maxPages,
        maxDetails,
        known,
        loc -> loc.startsWith("Testov") || loc.startsWith("Vzorovice"));
  }

  private static BoardAd ad(BoardReadResult r, String id) {
    return r.ads().stream().filter(a -> a.sourceAdId().equals(id)).findFirst().orElseThrow();
  }

  @Test
  void sourceCode() {
    assertThat(new DobraPraceReader().sourceCode()).isEqualTo("dobraprace");
  }

  @Test
  void listingIsDeduplicatedFilteredAndSweepIsComplete() throws Exception {
    FakeFetcher f = board();
    BoardReadResult r = new DobraPraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.seenIds()).containsExactlyInAnyOrder("9000001", "9000002", "9000003", "9000006");
    assertThat(r.completeSweep()).isTrue();
    assertThat(r.listingRequests()).isEqualTo(3);
    assertThat(r.detailRequests()).isEqualTo(4);
    assertThat(r.ads()).hasSize(4);
    assertThat(r.warnings()).isEmpty();
    assertThat(f.requested).noneMatch(u -> u.contains("odpovedet"));
  }

  @Test
  void hittingMaxListingPagesIsNotACompleteSweep() throws Exception {
    BoardReadResult r = new DobraPraceReader().read(ctx(board(), 2, 50, Set.of()));

    assertThat(r.completeSweep()).isFalse();
    assertThat(r.listingRequests()).isEqualTo(2);
    assertThat(r.seenIds()).hasSize(4);
    assertThat(r.warnings()).isNotEmpty();
  }

  @Test
  void aPageThatOnlyRepeatsAdsEndsTheListing() throws Exception {
    FakeFetcher f = board().serve(listingUrl(3), 200, fixture("listing-p2.html"));
    BoardReadResult r = new DobraPraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.completeSweep()).isTrue();
    assertThat(r.listingRequests()).isEqualTo(3);
  }

  @Test
  void knownIdsAreSeenButNotFetched() throws Exception {
    FakeFetcher f = board();
    BoardReadResult r = new DobraPraceReader().read(ctx(f, 10, 50, Set.of("9000001", "9000002")));

    assertThat(r.seenIds()).contains("9000001", "9000002");
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("9000003", "9000006");
    assertThat(r.detailRequests()).isEqualTo(2);
    assertThat(f.requested).noneMatch(u -> u.contains("9000001") && u.endsWith(".html"));
  }

  @Test
  void maxDetailsCapsDetailRequestsButNotSeenIds() throws Exception {
    BoardReadResult r = new DobraPraceReader().read(ctx(board(), 10, 2, Set.of()));

    assertThat(r.detailRequests()).isEqualTo(2);
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("9000001", "9000002");
    assertThat(r.seenIds()).hasSize(4);
    assertThat(r.completeSweep()).isTrue();
  }

  @Test
  void detailWithHourlyWageAndPlaceholderValidity() throws Exception {
    BoardReadResult r = new DobraPraceReader().read(ctx(board(), 10, 50, Set.of()));
    BoardAd a = ad(r, "9000001");

    assertThat(a.url()).isEqualTo(detailUrl("9000001", "testovaci-uklid"));
    assertThat(a.title()).isEqualTo("Úklid kanceláří");
    assertThat(a.employerName()).isEqualTo("Vzorová firma s.r.o.");
    assertThat(a.employerIco()).isNull();
    assertThat(a.wageFrom()).isEqualByComparingTo(new BigDecimal("150"));
    assertThat(a.wageTo()).isEqualByComparingTo(new BigDecimal("220"));
    assertThat(a.wageUnit()).isEqualTo("hour");
    assertThat(a.employmentTypes())
        .containsExactly("Plný úvazek", "Částečný úvazek", "ŽL/Kontrakt");
    assertThat(a.postedAt()).isEqualTo(LocalDate.of(2026, 11, 9));
    assertThat(a.validUntil()).isNull();
    assertThat(a.locations()).hasSize(1);
    assertThat(a.locations().getFirst().locality()).isEqualTo("Testov");
    assertThat(a.locations().getFirst().postalCode()).isNull();
    assertThat(a.locations().getFirst().street()).isNull();
  }

  @Test
  void detailWithMonthlyWageRealValidityAndTownPart() throws Exception {
    BoardReadResult r = new DobraPraceReader().read(ctx(board(), 10, 50, Set.of()));
    BoardAd a = ad(r, "9000002");

    assertThat(a.wageFrom()).isEqualByComparingTo(new BigDecimal("32200"));
    assertThat(a.wageTo()).isEqualByComparingTo(new BigDecimal("38200"));
    assertThat(a.wageUnit()).isEqualTo("month");
    assertThat(a.validUntil()).isEqualTo(LocalDate.of(2027, 1, 16));
    assertThat(a.postedAt()).isEqualTo(LocalDate.of(2026, 12, 17));
    assertThat(a.locations().getFirst().locality()).isEqualTo("Testov - Vzorová část");
  }

  @Test
  void descriptionIsTheFullTextWithParagraphBreaks() throws Exception {
    BoardReadResult r = new DobraPraceReader().read(ctx(board(), 10, 50, Set.of()));
    String d = ad(r, "9000001").description();

    assertThat(d)
        .contains("Hledáme posilu do týmu pro úklid kanceláří.")
        .contains("Pravidelný úklid kancelářských prostor a mytí oken.")
        .contains("Dohoda o provedení práce.")
        .contains("● Pečlivost\n● Spolehlivost\n● Zkušenost výhodou")
        .contains("Pracovní náplň\n\n● Pravidelný úklid")
        .doesNotContain("Krátký popis pro vyhledávače")
        .doesNotContain("Odpovědět na inzerát")
        .doesNotContain("ID:");
  }

  @Test
  void contactDataIsAbsentFromDescriptionAndRaw() throws Exception {
    BoardReadResult r = new DobraPraceReader().read(ctx(board(), 10, 50, Set.of()));

    for (BoardAd a : r.ads()) {
      String all = a.description() + a.raw().toString() + a.employerName();
      assertThat(all)
          .doesNotContain("777 000 111")
          .doesNotContain("Jan Vzorný")
          .doesNotContain("Vzorová 1")
          .doesNotContain("odpovedet");
    }
  }

  @Test
  void rawKeepsJsonLdAndListingFields() throws Exception {
    BoardReadResult r = new DobraPraceReader().read(ctx(board(), 10, 50, Set.of()));
    var raw = ad(r, "9000001").raw();

    assertThat(raw.path("jsonLd").path("@type").asString()).isEqualTo("JobPosting");
    assertThat(raw.path("listing").path("employer").asString()).isEqualTo("Vzorová firma s.r.o.");
    assertThat(raw.path("wageText").asString()).isEqualTo("150 - 220 Kč za hodinu");
  }

  @Test
  void goneDetailGoesIntoGoneIds() throws Exception {
    FakeFetcher f =
        board().serve(detailUrl("9000003", "testovaci-operator"), 410, fixture("gone.html"));
    BoardReadResult r = new DobraPraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.goneIds()).containsExactly("9000003");
    assertThat(r.seenIds()).doesNotContain("9000003");
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).doesNotContain("9000003");
    assertThat(r.completeSweep()).isTrue();
  }

  @Test
  void aFetchExceptionMidwayReturnsWhatWasReadAndWarns() throws Exception {
    FakeFetcher f = board();
    f.failOn = detailUrl("9000003", "testovaci-operator");
    BoardReadResult r = new DobraPraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.completeSweep()).isFalse();
    assertThat(r.ads()).extracting(BoardAd::sourceAdId).containsExactly("9000001", "9000002");
    assertThat(r.seenIds()).hasSize(4);
    assertThat(r.detailRequests()).isEqualTo(2);
    assertThat(r.warnings()).anyMatch(w -> w.contains("stopped"));
  }

  @Test
  void aFetchExceptionInTheListingStopsTheRun() throws Exception {
    FakeFetcher f = board();
    f.failOn = listingUrl(2);
    BoardReadResult r = new DobraPraceReader().read(ctx(f, 10, 50, Set.of()));

    assertThat(r.completeSweep()).isFalse();
    assertThat(r.ads()).isEmpty();
    assertThat(r.detailRequests()).isZero();
    assertThat(r.seenIds()).hasSize(3);
    assertThat(r.warnings()).isNotEmpty();
  }

  @Test
  void localityDropsParenthesisedParts() {
    assertThat(DobraPraceReader.localityOf("Vzorovice (okres Testov) (místo pracoviště)"))
        .isEqualTo("Vzorovice");
    assertThat(DobraPraceReader.localityOf("Testov - Část (místo pracoviště)"))
        .isEqualTo("Testov - Část");
  }
}
