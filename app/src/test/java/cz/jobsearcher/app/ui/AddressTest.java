package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AddressTest {
  @Test
  void dropsADanglingSlashAndSpacesThePostalCode() {
    assertThat(Address.format("Lidická 326/", "73581", "Testov"))
        .isEqualTo("Lidická 326, 735 81 Testov");
    assertThat(Address.format("Lidická 326 /", "73581", "Testov"))
        .isEqualTo("Lidická 326, 735 81 Testov");
  }

  @Test
  void keepsAnOrientationNumber() {
    assertThat(Address.format("Lidická 326/3a", "73581", "Testov"))
        .isEqualTo("Lidická 326/3a, 735 81 Testov");
    assertThat(Address.format("Lidická 326/3a, Čtvrť", "73581", "Testov"))
        .isEqualTo("Lidická 326/3a, Čtvrť, 735 81 Testov");
    assertThat(Address.format("Lidická 326/, Čtvrť", "73581", "Testov"))
        .isEqualTo("Lidická 326, Čtvrť, 735 81 Testov");
  }

  @Test
  void toleratesMissingParts() {
    assertThat(Address.format(null, "73581", "Testov")).isEqualTo("735 81 Testov");
    assertThat(Address.format("Lidická 326", null, "Testov")).isEqualTo("Lidická 326, Testov");
    assertThat(Address.format("Lidická 326", "123", null)).isEqualTo("Lidická 326, 123");
    assertThat(Address.format(null, null, null)).isEmpty();
    // an already spaced postal code is left alone
    assertThat(Address.format("X 1", "735 81", "Testov")).isEqualTo("X 1, 735 81 Testov");
  }
}
