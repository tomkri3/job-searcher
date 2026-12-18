package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AddressTest {
  @Test
  void dropsADanglingSlashAndSpacesThePostalCode() {
    assertThat(Address.format("Ozubená 12/", "99901", "Testov"))
        .isEqualTo("Ozubená 12, 999 01 Testov");
    assertThat(Address.format("Ozubená 12 /", "99901", "Testov"))
        .isEqualTo("Ozubená 12, 999 01 Testov");
  }

  @Test
  void keepsAnOrientationNumber() {
    assertThat(Address.format("Ozubená 12/3a", "99901", "Testov"))
        .isEqualTo("Ozubená 12/3a, 999 01 Testov");
    assertThat(Address.format("Ozubená 12/3a, Čtvrť", "99901", "Testov"))
        .isEqualTo("Ozubená 12/3a, Čtvrť, 999 01 Testov");
    assertThat(Address.format("Ozubená 12/, Čtvrť", "99901", "Testov"))
        .isEqualTo("Ozubená 12, Čtvrť, 999 01 Testov");
  }

  @Test
  void toleratesMissingParts() {
    assertThat(Address.format(null, "99901", "Testov")).isEqualTo("999 01 Testov");
    assertThat(Address.format("Ozubená 12", null, "Testov")).isEqualTo("Ozubená 12, Testov");
    assertThat(Address.format("Ozubená 12", "123", null)).isEqualTo("Ozubená 12, 123");
    assertThat(Address.format(null, null, null)).isEmpty();
    // an already spaced postal code is left alone
    assertThat(Address.format("X 1", "999 01", "Testov")).isEqualTo("X 1, 999 01 Testov");
  }
}
