package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class GuessGeneratorTest {
  private static List<String> domains(CompanyRef c, MatcherConfig cfg) {
    return GuessGenerator.guesses(c, cfg).stream().map(GuessGenerator.Guess::domain).toList();
  }

  @Test
  void domainEmbeddedInTheNameComesFirst() {
    assertThat(domains(new CompanyRef("1", "Xyzcorp.com s.r.o."), MatcherConfig.defaults()))
        .startsWith("xyzcorp.com");
  }

  @Test
  void nameAndMunicipality() {
    CompanyRef c = new CompanyRef("1", "Alfa Beta s.r.o.", "Dolnov");
    assertThat(domains(c, MatcherConfig.defaults()))
        .contains("alfabetadolnov.cz", "alfa-beta-dolnov.cz");
    // municipality already in the name: no duplicate pattern
    CompanyRef in = new CompanyRef("1", "Alfa Dolnov s.r.o.", "Dolnov");
    assertThat(domains(in, MatcherConfig.defaults())).doesNotContain("alfadolnovdolnov.cz");
  }

  @Test
  void acronymOfDistinctiveWords() {
    assertThat(
            domains(new CompanyRef("1", "Kovo Lesni Tvar Servis a.s."), MatcherConfig.defaults()))
        .contains("klt.cz");
  }

  @Test
  void fallbackTldsForTopTwoLabelsOnlyAndFlagged() {
    List<GuessGenerator.Guess> g =
        GuessGenerator.guesses(new CompanyRef("1", "Alfa Beta s.r.o."), MatcherConfig.defaults());
    assertThat(g)
        .filteredOn(GuessGenerator.Guess::fallback)
        .extracting(GuessGenerator.Guess::domain)
        .containsExactly(
            "alfabeta.com",
            "alfabeta.eu",
            "alfabeta.net",
            "alfa-beta.com",
            "alfa-beta.eu",
            "alfa-beta.net");
    assertThat(
            GuessGenerator.guesses(
                new CompanyRef("1", "Alfa Beta s.r.o."),
                new MatcherConfig(12, List.of(), 8, 3, true)))
        .noneMatch(GuessGenerator.Guess::fallback);
  }

  @Test
  void schoolPatterns() {
    CompanyRef fromName =
        new CompanyRef("1", "Základní škola Hornov, Jantarová 12, příspěvková organizace");
    assertThat(domains(fromName, MatcherConfig.defaults()))
        .contains("zsjantarova.cz", "zs-jantarova.cz");
    CompanyRef fromField = new CompanyRef("1", "Gymnázium Hornov", null, "Tichá", "5", null);
    assertThat(domains(fromField, MatcherConfig.defaults()))
        .contains("gymticha.cz", "gym-ticha.cz");
    CompanyRef mat = new CompanyRef("1", "Mateřská škola, Lipová 3");
    assertThat(domains(mat, MatcherConfig.defaults())).contains("mslipova.cz");
    assertThat(domains(new CompanyRef("1", "Alfa Beta s.r.o., Lipová 3"), MatcherConfig.defaults()))
        .doesNotContain("mslipova.cz", "zslipova.cz");
  }

  @Test
  void guessesAreCapped() {
    MatcherConfig cfg = new MatcherConfig(3, List.of(), 8, 3, true);
    assertThat(domains(new CompanyRef("1", "Alfa Beta Gamma Delta s.r.o.", "Dolnov"), cfg))
        .hasSize(3);
  }
}
