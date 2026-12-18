package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EducationLevelTest {
  @Test
  void everyStoredCodeHasALevel() {
    String[] codes = {
      "bezVzdel",
      "neuplZakl",
      "zaklPraktSkol",
      "nizsiStred",
      "nizsiStredOdbor",
      "stredOdborVyuc",
      "stredOdbor",
      "usoSMatVyuc",
      "usoSMat",
      "usv",
      "konz",
      "vyssOdbor",
      "bakal",
      "vysoka",
      "doktor"
    };
    for (String c : codes) {
      assertThat(EducationLevel.ofCode(c)).as(c).isNotNull();
    }
  }

  @Test
  void codesMapToTheirLevel() {
    assertThat(EducationLevel.ofCode("bezVzdel")).isEqualTo(EducationLevel.ZAKLADNI);
    assertThat(EducationLevel.ofCode("zaklPraktSkol")).isEqualTo(EducationLevel.ZAKLADNI);
    assertThat(EducationLevel.ofCode("stredOdborVyuc")).isEqualTo(EducationLevel.VYUCENI);
    assertThat(EducationLevel.ofCode("usoSMat")).isEqualTo(EducationLevel.MATURITA);
    assertThat(EducationLevel.ofCode("usv")).isEqualTo(EducationLevel.MATURITA);
    assertThat(EducationLevel.ofCode("vyssOdbor")).isEqualTo(EducationLevel.VOS);
    assertThat(EducationLevel.ofCode("bakal")).isEqualTo(EducationLevel.VS);
    assertThat(EducationLevel.ofCode("doktor")).isEqualTo(EducationLevel.VS);
  }

  @Test
  void unknownAndMissingHaveNoLevel() {
    assertThat(EducationLevel.ofCode(null)).isNull();
    assertThat(EducationLevel.ofCode("neco")).isNull();
  }

  @Test
  void parameterValuesParseAndInvalidOnesAreIgnored() {
    assertThat(EducationLevel.ofParam("maturita")).isEqualTo(EducationLevel.MATURITA);
    assertThat(EducationLevel.ofParam("vs")).isEqualTo(EducationLevel.VS);
    assertThat(EducationLevel.ofParam("")).isNull();
    assertThat(EducationLevel.ofParam(null)).isNull();
    assertThat(EducationLevel.ofParam("doktor")).isNull();
  }
}
