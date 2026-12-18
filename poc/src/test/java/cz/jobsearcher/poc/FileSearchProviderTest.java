package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cz.jobsearcher.websites.CompanyRef;
import cz.jobsearcher.websites.FetchResult;
import cz.jobsearcher.websites.MatchCache;
import cz.jobsearcher.websites.RawResponseCapture;
import cz.jobsearcher.websites.SearchException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** No network: the provider only reads a file. */
class FileSearchProviderTest {
  @TempDir Path dir;

  private static final String OK =
      "{\"ico\":\"00012345\",\"engine\":\"seznam\",\"query\":\"q\",\"searchedAt\":\"2026-12-18T10:00:00Z\","
          + "\"status\":\"ok\",\"hits\":[{\"rank\":1,\"url\":\"https://firma-a.cz/\",\"title\":\"Firma A\","
          + "\"snippet\":\"s\"},{\"rank\":2,\"url\":\"https://b.cz/x\",\"title\":\"B\",\"snippet\":\"\"}]}";
  private static final String NONE = "{\"ico\":\"22222222\",\"status\":\"no_results\",\"hits\":[]}";
  private static final String CAPTCHA = "{\"ico\":\"33333333\",\"status\":\"captcha\",\"hits\":[]}";
  private static final String ERROR = "{\"ico\":\"44444444\",\"status\":\"error\",\"hits\":[]}";

  private Path file(String... lines) throws Exception {
    Path f = dir.resolve("hits.jsonl");
    Files.writeString(f, String.join("\n", lines), StandardCharsets.UTF_8);
    return f;
  }

  @Test
  void looksUpByLeadingIcoKeepingLeadingZeros() throws Exception {
    var p = new FileSearchProvider(file(OK, NONE));
    assertThat(p.name()).isEqualTo("seznam-chrome");
    assertThat(p.search("00012345"))
        .extracting("url")
        .containsExactly("https://firma-a.cz/", "https://b.cz/x");
    // the matcher's query is ico + " " + name; the exact query string does not matter
    assertThat(p.search("00012345 Firma A")).hasSize(2);
    assertThat(p.search("22222222 whatever")).isEmpty();
  }

  @Test
  void customNameIsUsedForCacheKeys() throws Exception {
    assertThat(new FileSearchProvider(file(OK), "bing-chrome").name()).isEqualTo("bing-chrome");
  }

  @Test
  void missingIcoAndBadStatusThrow() throws Exception {
    var p = new FileSearchProvider(file(OK, CAPTCHA, ERROR));
    assertThatThrownBy(() -> p.search("99999999 x")).isInstanceOf(SearchException.class);
    assertThatThrownBy(() -> p.search("33333333 x"))
        .isInstanceOf(SearchException.class)
        .hasMessageContaining("captcha");
    assertThatThrownBy(() -> p.search("44444444")).isInstanceOf(SearchException.class);
    assertThatThrownBy(() -> p.search("no ico here")).isInstanceOf(SearchException.class);
  }

  @Test
  void rawLineIsCapturedForTheCache() throws Exception {
    var p = new FileSearchProvider(file(OK));
    RawResponseCapture.clear();
    p.search("00012345 x");
    assertThat(RawResponseCapture.take()).isEqualTo(OK);
    assertThat(RawResponseCapture.take()).isNull();
  }

  @Test
  void partialLastLineIsIgnored() throws Exception {
    var p =
        new FileSearchProvider(
            file(OK, NONE, "{\"ico\":\"55555555\",\"status\":\"ok\",\"hits\":[{\"rank\":1,\"ur"));
    assertThat(p.size()).isEqualTo(2);
    assertThatThrownBy(() -> p.search("55555555 x")).isInstanceOf(SearchException.class);
    assertThat(p.search("00012345")).hasSize(2);
  }

  @Test
  void matcherUsesFileHitsAndStoresThemUnderTheProviderName() throws Exception {
    var provider = new FileSearchProvider(file(OK), "seznam-chrome");
    var cache = new MatchCache(dir.resolve("cache"));
    var runner =
        new MatchRunner(
            label -> url -> new FetchResult.Failed("offline"),
            new BudgetedSearchProvider(provider, Integer.MAX_VALUE),
            cache,
            host -> false,
            1);
    var rows = runner.run(List.of(new CompanyRef("00012345", "Zorbex Machines s.r.o.")));
    assertThat(rows).hasSize(1);
    assertThat(Files.isDirectory(dir.resolve("cache").resolve("search").resolve("seznam-chrome")))
        .isTrue();
    assertThat(Files.exists(dir.resolve("cache").resolve("search").resolve("brave"))).isFalse();
  }

  @Test
  void searchHitsAndLiveBudgetCannotBeCombined() {
    assertThatThrownBy(() ->
            PocMain.checkSearchOptions(
                List.of("--search-hits", "h.jsonl", "--live-search-budget", "5")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("--live-search-budget");
    PocMain.checkSearchOptions(List.of("--search-hits", "h.jsonl"));
    PocMain.checkSearchOptions(List.of("--live-search-budget", "5"));
  }
}
