package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NameSimilarityTest {
  @Test
  void distinctiveTokensSkipLegalGenericAndTown() {
    CompanyRef c = new CompanyRef("1", "Zorbex Trade Townville servis s.r.o.", "Townville");
    assertThat(NameSimilarity.distinctiveTokens(c)).containsExactly("zorbex");
  }

  @Test
  void resemblance() {
    CompanyRef c = new CompanyRef("1", "Zorbex Machines a.s.");
    assertThat(NameSimilarity.resembles("zorbex.cz", c)).isTrue();
    assertThat(NameSimilarity.resembles("my-zorbex-shop.cz", c)).isTrue();
    assertThat(NameSimilarity.resembles("firmy.cz", c)).isFalse();
    assertThat(NameSimilarity.resembles(null, c)).isFalse();
  }

  @Test
  void acronymAndShortNames() {
    CompanyRef c = new CompanyRef("1", "Kovo Lesni Tvar Obalovy a.s.");
    assertThat(NameSimilarity.acronym(c)).isEqualTo("klto");
    assertThat(NameSimilarity.resembles("klto.cz", c)).isTrue();
    CompanyRef abc = new CompanyRef("1", "ABC Trade spol. s r.o.");
    assertThat(NameSimilarity.resembles("abctrade.cz", abc)).isTrue(); // equals a guess
    assertThat(NameSimilarity.resembles("trade-portal.cz", abc)).isFalse();
  }
}
