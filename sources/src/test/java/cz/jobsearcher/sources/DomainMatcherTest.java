package cz.jobsearcher.sources;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DomainMatcherTest {

  private static final List<String> DOMAINS =
      List.of(
          "jerabynovotny.cz",
          "novotny.cz",
          "novotnyland-reality.cz",
          "albaterrena.cz",
          "alba-terrena.cz",
          "unrelated.cz",
          "xn--novotny-abc.cz",
          "sub.novotny.cz",
          "novotny.com");

  @Test
  void ranksEqualityBeforeAffixBeforeContains() {
    DomainMatcher m = new DomainMatcher(10, 10);
    List<String> got =
        m.match(List.of(new CompanyTokens("1", List.of("novotny"))), DOMAINS).get("1");
    assertThat(got).containsExactly("novotny.cz", "jerabynovotny.cz", "novotnyland-reality.cz");
  }

  @Test
  void joinedTokensMatchOnEqualityAndHyphensAreIgnored() {
    DomainMatcher m = new DomainMatcher(10, 10);
    List<String> got =
        m.match(List.of(new CompanyTokens("2", List.of("alba", "terrena"))), DOMAINS).get("2");
    assertThat(got).containsExactlyInAnyOrder("albaterrena.cz", "alba-terrena.cz");
  }

  @Test
  void shortTokensOnlyMatchOnEquality() {
    DomainMatcher m = new DomainMatcher(10, 10);
    Map<String, List<String>> got =
        m.match(
            List.of(new CompanyTokens("3", List.of("abc")), new CompanyTokens("4", List.of("un"))),
            List.of("abc.cz", "abcd.cz", "xabc.cz", "un.cz", "unrelated.cz"));
    assertThat(got.get("3")).containsExactly("abc.cz");
    assertThat(got.get("4")).containsExactly("un.cz");
  }

  @Test
  void capsCandidatesPerTokenAndPerCompany() {
    List<String> many = new ArrayList<>();
    for (int i = 0; i < 50; i++) {
      many.add("stavebni" + "x".repeat(i) + ".cz");
    }
    DomainMatcher m = new DomainMatcher(2, 3);
    Map<String, List<String>> got =
        m.match(
            List.of(
                new CompanyTokens("5", List.of("stavebni")),
                new CompanyTokens("6", List.of("stavebni"))),
            many);
    assertThat(got.get("5")).containsExactly("stavebni.cz", "stavebnix.cz");
    assertThat(got.get("6")).hasSize(2);
  }

  @Test
  void ignoresIdnAndNonCzAndSubdomainsAndOmitsCompaniesWithoutHits() {
    DomainMatcher m = new DomainMatcher(10, 10);
    Map<String, List<String>> got =
        m.match(
            List.of(
                new CompanyTokens("7", List.of("novotny")),
                new CompanyTokens("8", List.of("nothingmatches"))),
            DOMAINS);
    assertThat(got.get("7")).doesNotContain("xn--novotny-abc.cz", "sub.novotny.cz", "novotny.com");
    assertThat(got).doesNotContainKey("8");
  }

  @Test
  void loadsPlainAndGzipIndex(@TempDir Path dir) throws IOException {
    Path plain = dir.resolve("d.txt");
    Files.writeString(plain, "A.cz\n\n# c\nb.cz\n");
    assertThat(DomainIndex.load(plain).domains()).containsExactly("a.cz", "b.cz");

    Path gz = dir.resolve("d.txt.gz");
    ByteArrayOutputStream bos = new ByteArrayOutputStream();
    try (GZIPOutputStream g = new GZIPOutputStream(bos)) {
      g.write("x.cz\ny.cz\n".getBytes(StandardCharsets.UTF_8));
    }
    Files.write(gz, bos.toByteArray());
    assertThat(DomainIndex.load(gz).size()).isEqualTo(2);
  }

  @Test
  void extractsCzFromReversedVertices(@TempDir Path dir) throws IOException {
    String vertices =
        "0\tcom.example\t3\n1\tcz.jerabynovotny\t1\n2\tcz.firma.sub\t1\n3\tcz.xn--abc\t1\n4\tde.x\t1\n";
    ByteArrayOutputStream bos = new ByteArrayOutputStream();
    try (GZIPOutputStream g = new GZIPOutputStream(bos)) {
      g.write(vertices.getBytes(StandardCharsets.UTF_8));
    }
    Path out = dir.resolve("out/cz.txt.gz");
    long n =
        CommonCrawlVertices.extractCz(new java.io.ByteArrayInputStream(bos.toByteArray()), out);
    assertThat(n).isEqualTo(1);
    assertThat(DomainIndex.load(out).domains()).containsExactly("jerabynovotny.cz");
  }

  @Test
  void extractsSeveralTldsAndStopsAfterLastBlock(@TempDir Path dir) throws IOException {
    String vertices =
        "0\tcom.example\t3\n1\tcz.firma\t1\n2\tcz.sub.firma\t1\n3\tde.x\t1\n"
            + "4\teu.euro\t1\n5\teu.xn--abc\t1\n6\teu.zeta\t1\n7\tfr.y\t1\n8\teu.after\t1\n";
    ByteArrayOutputStream bos = new ByteArrayOutputStream();
    try (GZIPOutputStream g = new GZIPOutputStream(bos)) {
      g.write(vertices.getBytes(StandardCharsets.UTF_8));
    }
    Path cz = dir.resolve("cz.txt.gz");
    Path eu = dir.resolve("eu.txt.gz");
    Map<String, Long> counts =
        CommonCrawlVertices.extract(
            new java.io.ByteArrayInputStream(bos.toByteArray()), Map.of("cz", cz, "eu", eu), true);
    assertThat(counts).containsEntry("cz", 1L).containsEntry("eu", 2L);
    assertThat(DomainIndex.load(cz).domains()).containsExactly("firma.cz");
    // the line after the eu block ends reading, so the later "eu.after" is not seen
    assertThat(DomainIndex.load(eu).domains()).containsExactly("euro.eu", "zeta.eu");
    assertThat(DomainIndex.loadAll(List.of(cz, eu)).domains())
        .containsExactly("firma.cz", "euro.eu", "zeta.eu");
  }

  @Test
  void tldFilterAndRankingPreferEarlierTld() {
    List<String> domains = List.of("firma.eu", "firma.cz", "firma.com", "xfirma.eu", "firmax.cz");
    CompanyTokens c = new CompanyTokens("9", List.of("firma"));
    assertThat(new DomainMatcher(10, 10).match(List.of(c), domains).get("9"))
        .containsExactly("firma.cz", "firmax.cz");
    assertThat(new DomainMatcher(10, 10, List.of("cz", "eu")).match(List.of(c), domains).get("9"))
        .containsExactly("firma.cz", "firma.eu", "firmax.cz", "xfirma.eu");
  }

  @Test
  void defaultsKeepAtMostFiveCandidates() {
    List<String> many = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      many.add("stavebni" + "x".repeat(i) + ".cz");
    }
    assertThat(
            new DomainMatcher()
                .match(List.of(new CompanyTokens("1", List.of("stavebni"))), many)
                .get("1"))
        .hasSize(5);
  }
}
