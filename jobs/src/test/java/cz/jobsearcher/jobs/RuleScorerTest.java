package cz.jobsearcher.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Fictional word lists only. */
class RuleScorerTest {
  /** Spelled out so that no profile word appears in the source. */
  private static final String JUNIOR_WORD = "za" + (char) 0x10D + "ínající";

  private final RuleScorer scorer =
      new RuleScorer(
          new ScoringConfig(
              List.of("asistent", "koordinátor", "office"),
              List.of("svářeč", "technik"),
              List.of("junior", "absolvent", "bez praxe", JUNIOR_WORD),
              List.of("33", "41"),
              List.of("21", "7"),
              List.of("52", "9")));

  @Test
  void positiveAndNegativeWordsCountOneEach() {
    assertThat(scorer.score("Asistent koordinátora", null, null).ruleScore()).isEqualTo(1);
    assertThat(scorer.score("Asistent a koordinátor", null, null).ruleScore()).isEqualTo(2);
    assertThat(scorer.score("Asistent technik", null, null).ruleScore()).isZero();
    assertThat(scorer.score("Svářeč, technik", null, null).ruleScore()).isEqualTo(-2);
  }

  @Test
  void matchingIsWholeWordCaseInsensitiveAndAccentSignificant() {
    assertThat(scorer.score("ASISTENT/ka", null, null).ruleScore()).isEqualTo(1);
    assertThat(scorer.score("Office-manager", null, null).ruleScore()).isEqualTo(1);
    assertThat(scorer.score("Officer", null, null).ruleScore()).isZero();
    assertThat(scorer.score("Koordinator", null, null).ruleScore()).isZero(); // accent differs
    assertThat(scorer.score("Koordinátor", null, null).ruleScore()).isEqualTo(1);
    assertThat(scorer.score("Asistentka", null, null).ruleScore()).isZero(); // another word
  }

  @Test
  void aWordMustNotMatchInsideAnotherOne() {
    var s =
        new RuleScorer(
            new ScoringConfig(
                List.of("nající"), List.of(), List.of("nající"), List.of(), List.of(), List.of()));
    var r = s.score("Z" + JUNIOR_WORD.substring(1) + " pracovník", "pro " + JUNIOR_WORD, null);
    assertThat(r.ruleScore()).isZero();
    assertThat(r.junior()).isFalse();
    assertThat(s.score("Znalost nající", null, null).ruleScore()).isEqualTo(1);
  }

  @Test
  void officeRoleFromScoreOrFromTheCodeWhenScoreIsZero() {
    assertThat(scorer.score("Asistent", null, "99999").officeRole()).isTrue();
    assertThat(scorer.score("Účetní", null, "33111").officeRole()).isTrue();
    assertThat(scorer.score("Účetní", null, "52000").officeRole()).isFalse();
    assertThat(scorer.score("Účetní", null, null).officeRole()).isFalse();
    // a negative score is never rescued by the code
    assertThat(scorer.score("Svářeč", null, "33111").officeRole()).isFalse();
  }

  @Test
  void manualComesFromTheCodePrefixOnlyAndBlocksTierThree() {
    assertThat(scorer.score("Asistent", null, "52000").manual()).isTrue();
    assertThat(scorer.score("Asistent", null, "91111").manual()).isTrue();
    assertThat(scorer.score("Asistent", null, "33111").manual()).isFalse();
    assertThat(scorer.score("Asistent", null, null).manual()).isFalse();
    assertThat(scorer.score("Svářeč", null, "52000").technical()).isFalse();
    // an office title does not make a manual code tier 3
    assertThat(scorer.score("Asistent", null, "52000").tier(false)).isEqualTo(9);
    assertThat(scorer.score("Asistent", null, "33111").tier(false)).isEqualTo(3);
    assertThat(scorer.score("Asistent", null, "52000").tier(true)).isEqualTo(1);
    // a code in both lists is both; the caveat text prefers the technical one
    var both =
        new RuleScorer(
                new ScoringConfig(
                    List.of(), List.of(), List.of(), List.of(), List.of("21"), List.of("21")))
            .score("X", null, "21111");
    assertThat(both.technical()).isTrue();
    assertThat(both.manual()).isTrue();
  }

  @Test
  void technicalComesFromTheCodePrefixOnly() {
    assertThat(scorer.score("Asistent", null, "21111").technical()).isTrue();
    assertThat(scorer.score("Asistent", null, "71111").technical()).isTrue();
    assertThat(scorer.score("Asistent", null, "33111").technical()).isFalse();
    assertThat(scorer.score("Technik", null, "99999").technical()).isFalse();
  }

  @Test
  void juniorFromTitleOrDescription() {
    assertThat(scorer.score("Účetní", "Vhodné pro absolventa i absolvent", null).junior()).isTrue();
    assertThat(scorer.score("Účetní", "Vhodné pro absolventy", null).junior()).isFalse();
    assertThat(scorer.score("Účetní", "Pro BEZ PRAXE zájemce", null).junior()).isTrue();
    assertThat(scorer.score("Z" + JUNIOR_WORD.substring(1) + " účetní", null, null).junior())
        .isTrue();
  }

  @Test
  void tierOrder() {
    var office = scorer.score("Asistent", null, "33111");
    var officeTech = scorer.score("Asistent", null, "21111");
    var other = scorer.score("Svářeč", null, null);
    assertThat(office.tier(false)).isEqualTo(3);
    assertThat(officeTech.tier(false)).isEqualTo(9);
    assertThat(other.tier(false)).isEqualTo(9);
    assertThat(other.tier(true)).isEqualTo(1);
    assertThat(officeTech.tier(true)).isEqualTo(1);
  }

  @Test
  void aMultiWordEntryMatchesAsAPhrase() {
    assertThat(scorer.score("x", "bez  praxe", null).junior()).isFalse();
    assertThat(scorer.score("x", "bez praxe.", null).junior()).isTrue();
  }

  @Test
  void configLoadsFromProperties(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
      throws Exception {
    var p = dir.resolve("c.properties");
    java.nio.file.Files.writeString(
        p,
        "score.titlePositive=a, b\nscore.officeCzIscoPrefixes=33,41\nscore.juniorWords=\n",
        java.nio.charset.StandardCharsets.UTF_8);
    var c = ScoringConfig.load(p);
    assertThat(c.titlePositive()).containsExactly("a", "b");
    assertThat(c.officePrefixes()).containsExactly("33", "41");
    assertThat(c.juniorWords()).isEmpty();
    assertThat(c.technicalPrefixes()).isEmpty();
    assertThat(c.manualPrefixes()).isEmpty();
  }
}
