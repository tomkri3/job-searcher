package cz.jobsearcher.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextTest {

  @Test
  void titleIsFoldedForMergeKey() {
    assertThat(Text.titleNorm("Operátor/ka")).isEqualTo("operator");
    assertThat(Text.titleNorm("Operátor(ka)")).isEqualTo("operator");
    assertThat(Text.titleNorm("Učitel/ice")).isEqualTo("ucitel");
    assertThat(Text.titleNorm("Pomocný/á pracovník/pracovnice")).isEqualTo("pomocny pracovnik");
    assertThat(Text.titleNorm("  Skladník,  obsluha VZV (m/ž) ")).isEqualTo("skladnik obsluha vzv");
    assertThat(Text.titleNorm("Software Developer (m/f/d)")).isEqualTo("software developer");
    assertThat(Text.titleNorm("Řidič - kurýr!")).isEqualTo("ridic kuryr");
    assertThat(Text.titleNorm(null)).isEmpty();
  }

  @Test
  void descriptionScrubDropsContactLinesAndPatterns() {
    String in =
        "Nabízíme práci.\n"
            + "Kontakt: Jana Fiktivní\n"
            + "  první kontakt osobně\n"
            + "TELEFON 555 010 123\n"
            + "E-mail: hr@zorbex.example\n"
            + "Volejte na 555 010 124 nebo pište na hr@zorbex.example dnes.\n"
            + "Plat 25 000 - 30 000 Kč.";
    String out = Text.scrubDescription(in);
    assertThat(out).contains("Nabízíme práci.").contains("Plat 25 000 - 30 000 Kč.");
    assertThat(out).doesNotContain("Kontakt").doesNotContain("@").doesNotContain("555");
    assertThat(out).contains("Volejte na");
  }
}
