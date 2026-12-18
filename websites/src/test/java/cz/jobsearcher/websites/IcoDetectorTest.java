package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IcoDetectorTest {
  private static final String ICO = "12345678";

  @Test
  void positiveForms() {
    assertThat(IcoDetector.matches("Firma s.r.o., IČ: 12345678, Praha", ICO)).isTrue();
    assertThat(IcoDetector.matches("IČO 123 45 678", ICO)).isTrue();
    assertThat(IcoDetector.matches("IČ 12 34 56 78", ICO)).isTrue();
    assertThat(IcoDetector.matches("IČO:12345678", ICO)).isTrue();
    assertThat(IcoDetector.matches("ICO: 12345678", ICO)).isTrue();
    assertThat(IcoDetector.matches("Company ID: 12345678", ICO)).isTrue();
    assertThat(IcoDetector.matches("IČ 12345678", ICO)).isTrue();
    assertThat(IcoDetector.matches("IČ/DIČ: 12345678 / CZ12345678", ICO)).isTrue();
    assertThat(IcoDetector.matches("IČO: 12345678 110 00 Praha", ICO)).isTrue();
  }

  @Test
  void dic() {
    assertThat(IcoDetector.matches("DIČ: CZ12345678", ICO)).isTrue();
    assertThat(IcoDetector.matches("VAT CZ 12345678", ICO)).isTrue();
  }

  @Test
  void nearMissesAndLongerNumbers() {
    assertThat(IcoDetector.matches("IČO: 12345679", ICO)).isFalse();
    assertThat(IcoDetector.matches("IČO: 1234567", ICO)).isFalse();
    assertThat(IcoDetector.matches("IČO: 123456789", ICO)).isFalse();
    assertThat(IcoDetector.matches("IČO: 912345678", ICO)).isFalse();
    assertThat(IcoDetector.matches("DIČ: CZ123456789", ICO)).isFalse();
    assertThat(IcoDetector.matches("DIČ: CZ1234567890", ICO)).isFalse();
    assertThat(IcoDetector.matches("Tel: 12345678", ICO)).isFalse();
    assertThat(IcoDetector.matches("objednávka 12345678", ICO)).isFalse();
    assertThat(IcoDetector.matches("IČO: 87654321", ICO)).isFalse();
  }

  @Test
  void leadingZerosMayBeDroppedOnlyAfterLabel() {
    String z = "00177041";
    assertThat(IcoDetector.matches("IČ: 177041", z)).isTrue();
    assertThat(IcoDetector.matches("IČO 177 041", z)).isTrue();
    assertThat(IcoDetector.matches("Company ID: 177041", z)).isTrue();
    assertThat(IcoDetector.matches("IČ: 00177041", z)).isTrue();
    assertThat(IcoDetector.matches("tel 177041", z)).isFalse();
    assertThat(IcoDetector.matches("IČ: 9177041", z)).isFalse();
    assertThat(IcoDetector.matches("IČ: 1770412", z)).isFalse();
    assertThat(IcoDetector.matches("IČ: 17704", z)).isFalse();
    assertThat(IcoDetector.matches("IČ: 177041", "12345678")).isFalse();
  }

  @Test
  void labelledIcosAreCountedDistinct() {
    assertThat(
            IcoDetector.labelledIcos(
                "IČO: 11111111; IČ 222 222 22; IČO 11111111; tel 33333333; IČO 1234567"))
        .containsExactlyInAnyOrder("11111111", "22222222");
  }
}
