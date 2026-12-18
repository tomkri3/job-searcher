package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ParkedPageDetectorTest {
  @Test
  void detectsParkedAndPlaceholders() {
    assertThat(ParkedPageDetector.isParked("", "Tato doména je na prodej. Kontaktujte nás."))
        .isTrue();
    assertThat(ParkedPageDetector.isParked("example.cz", "This domain is for sale")).isTrue();
    assertThat(
            ParkedPageDetector.isParked(
                "Welcome to nginx!", "Welcome to nginx! If you see this page"))
        .isTrue();
    assertThat(ParkedPageDetector.isParked("Apache2 Ubuntu Default Page: It works", "")).isTrue();
  }

  @Test
  void largeRealPageIsNotParked() {
    String big = "Naše služby ".repeat(500) + " domain for sale";
    assertThat(ParkedPageDetector.isParked("Firma", big)).isFalse();
    assertThat(ParkedPageDetector.isParked("Firma", "Vítejte u nás, IČO 12345678")).isFalse();
  }
}
