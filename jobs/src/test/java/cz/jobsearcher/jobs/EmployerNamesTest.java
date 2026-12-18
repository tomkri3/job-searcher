package cz.jobsearcher.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Fictional names only. */
class EmployerNamesTest {

  @Test
  void legalFormsCaseDiacriticsAndPunctuationAreIgnored() {
    for (String s :
        new String[] {
          "Zorbex Stroje s.r.o.",
          "ZORBEX STROJE, spol. s r.o.",
          "Zorbex  Stroje",
          "Zorbéx Stroje a.s.",
          "Zorbex Stroje v.o.s.",
          "Zorbex Stroje k.s.",
          "Zorbex Stroje z.s.",
          "Zorbex Stroje o.p.s.",
          "Zorbex Stroje s.p.",
          "Zorbex Stroje z.ú."
        }) {
      assertThat(EmployerNames.normalise(s)).as(s).isEqualTo("zorbex stroje");
    }
    assertThat(EmployerNames.normalise(null)).isEmpty();
    assertThat(EmployerNames.normalise("s.r.o.")).isEqualTo("s r o");
  }

  @Test
  void aUniqueNameGivesTheIco_anAmbiguousOrUnknownOneNone() {
    var names =
        EmployerNames.of(
            Map.of(
                "00000001", "Zorbex Stroje s.r.o.",
                "00000002", "Quillon a.s.",
                "00000003", "Twin s.r.o.",
                "00000004", "Twin a.s."));
    assertThat(names.ico("ZORBEX stroje, spol. s r.o.")).contains("00000001");
    assertThat(names.ico("Quillon")).contains("00000002");
    assertThat(names.ico("Twin")).isEmpty();
    assertThat(names.ico("Nobody")).isEmpty();
    assertThat(names.ico(null)).isEmpty();
  }
}
