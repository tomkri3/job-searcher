package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class NameNormalizerTest {

  @Test
  void stripsLegalFormVariants() {
    assertThat(NameNormalizer.words("ABC Trade spol. s r. o.")).containsExactly("abc", "trade");
    assertThat(NameNormalizer.words("ABC Trade spol. s r.o.")).containsExactly("abc", "trade");
    assertThat(NameNormalizer.words("ABC Trade s.r.o.")).containsExactly("abc", "trade");
    assertThat(NameNormalizer.words("ABC Trade, s. r. o.")).containsExactly("abc", "trade");
    assertThat(NameNormalizer.words("Foo Bar a.s.")).containsExactly("foo", "bar");
    assertThat(NameNormalizer.words("Foo Bar, a. s.")).containsExactly("foo", "bar");
    assertThat(NameNormalizer.words("Foo Bar v.o.s.")).containsExactly("foo", "bar");
    assertThat(NameNormalizer.words("Foo Bar, z.ú.")).containsExactly("foo", "bar");
    assertThat(NameNormalizer.words("Foo Bar o.p.s.")).containsExactly("foo", "bar");
    assertThat(NameNormalizer.words("Foo Bar SE")).containsExactly("foo", "bar");
    assertThat(NameNormalizer.words("Foo Bar, družstvo")).containsExactly("foo", "bar");
    assertThat(NameNormalizer.words("Vojenské lesy a statky ČR, s.p."))
        .containsExactly("vojenske", "lesy", "a", "statky", "cr");
  }

  @Test
  void stripsStateEnterpriseAndDiacritics() {
    assertThat(NameNormalizer.words("NAŠE VOJSKO, TISKÁRNA, PRAHA, státní podnik"))
        .containsExactly("nase", "vojsko", "tiskarna", "praha");
  }

  @Test
  void generatesOrderedCappedCandidates() {
    assertThat(NameNormalizer.candidateLabels("ABC Trade spol. s r. o.", 5))
        .containsExactly("abctrade", "abc-trade");
    List<String> c =
        NameNormalizer.candidateLabels("NAŠE VOJSKO, TISKÁRNA, PRAHA, státní podnik", 5);
    assertThat(c).startsWith("nasevojskotiskarnapraha", "nase-vojsko-tiskarna-praha", "nasevojsko");
    assertThat(c).hasSizeLessThanOrEqualTo(5).doesNotHaveDuplicates();
    assertThat(NameNormalizer.candidateLabels("Alpha Beta Gamma Delta s.r.o.", 3)).hasSize(3);
  }

  @Test
  void firstWordOnlyWhenDistinctive() {
    assertThat(NameNormalizer.candidateLabels("Kovotex Plus s.r.o.", 5)).contains("kovotex");
    assertThat(NameNormalizer.candidateLabels("Česká Doprava s.r.o.", 5)).doesNotContain("ceska");
  }

  @Test
  void naturalPersonNames() {
    assertThat(NameNormalizer.candidateLabels("Ing. Jan Novák", 5))
        .containsExactly("jannovak", "jan-novak");
    assertThat(NameNormalizer.candidateLabels("Petra Svobodová, fyzická osoba", 5))
        .startsWith("petrasvobodova", "petra-svobodova");
  }

  @Test
  void rejectsInvalidLabels() {
    assertThat(NameNormalizer.candidateLabels("A s.r.o.", 5)).isEmpty();
    assertThat(NameNormalizer.candidateLabels("", 5)).isEmpty();
  }
}
