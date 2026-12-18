package cz.jobsearcher.jobs.boards;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Fictional names only. */
class LocalitiesTest {
  final Localities loc =
      new Localities(
          Map.of(
              "900001", "Testov",
              "900002", "Horní-Dolní",
              "900003", "Horní",
              "900004", "Sváteč",
              "900009", "Elsewhere"),
          Set.of("900001", "900002", "900003", "900004"));

  @Test
  void townAndTownPartsMapToTheTown() {
    for (String s :
        new String[] {
          "Testov",
          "TESTOV",
          " testov ",
          "Testov - Střed",
          "Testov-Střed",
          "Testov – Střed",
          "Testov 3",
          "Testov, Střed",
          "Testov  -  Střed"
        }) {
      assertThat(loc.code(s)).as(s).contains("900001");
    }
  }

  @Test
  void aNameWithAHyphenIsNotSplit_theLongestKnownNameWins() {
    assertThat(loc.code("Horní-Dolní")).contains("900002");
    assertThat(loc.code("Horní - Dolní")).contains("900002");
    assertThat(loc.code("HORNI-DOLNI - Střed")).contains("900002");
    assertThat(loc.code("Horní-Střed")).contains("900003");
    assertThat(loc.code("Horní")).contains("900003");
  }

  @Test
  void diacriticsDoNotMatter() {
    assertThat(loc.code("Svatec")).contains("900004");
    assertThat(loc.code("Sváteč - Část")).contains("900004");
  }

  @Test
  void otherPlacesWholeCountryAndJunkMapToNothing() {
    assertThat(loc.code("Testovice")).isEmpty();
    assertThat(loc.code("Elsewhere")).isEmpty(); // not an area code
    assertThat(loc.code("Celá ČR")).isEmpty();
    assertThat(loc.inArea("Celá ČR")).isFalse();
    assertThat(loc.code("")).isEmpty();
    assertThat(loc.code(null)).isEmpty();
    assertThat(loc.inArea("Testov - Střed")).isTrue();
  }

  @Test
  void aNameSharedByTwoCodesIsAmbiguous() {
    var l = new Localities(Map.of("1", "Same", "2", "Same"), Set.of("1", "2"));
    assertThat(l.code("Same")).isEmpty();
  }
}
