package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EvidenceCheckerTest {
  private final EvidenceChecker c =
      new EvidenceChecker(
          new CompanyRef(
              "12345678", "Zorbex Machines s.r.o.", "Townville", "Tichá", "1687/1", "700 30"));

  @Test
  void nameWithStreetAndNumber() {
    assertThat(c.nameAndAddress("Zorbex Machines s.r.o., Tichá 1687/1, Townville")).isTrue();
    assertThat(c.nameAndAddress("Zorbex Machines, ul. Tichá 1687 / 1")).isTrue();
  }

  @Test
  void nameWithPostalCode() {
    assertThat(c.nameAndAddress("Zorbex Machines, 700 30 Townville")).isTrue();
    assertThat(c.nameAndAddress("Zorbex Machines, 70030 Townville")).isTrue();
  }

  @Test
  void nearMisses() {
    assertThat(c.nameAndAddress("Machines only, Tichá 1687/1")).isFalse();
    assertThat(c.nameAndAddress("Zorbex Machines, Tichá 16")).isFalse();
    assertThat(c.nameAndAddress("Zorbex Machines, Jiná 1687/1")).isFalse();
    assertThat(c.nameAndAddress("Zorbex Machines, 700 301")).isFalse();
    assertThat(c.nameAndAddress("Zorbex Machines, 1700 30")).isFalse();
    assertThat(c.nameAndAddress("Zorbex Machines, nothing else")).isFalse();
  }

  @Test
  void icoPreferredAndGatingWorks() {
    assertThat(c.check("IČO 12345678 Zorbex Machines Tichá 1687/1", true))
        .isEqualTo(EvidenceType.ICO);
    assertThat(c.check("Zorbex Machines Tichá 1687/1", true))
        .isEqualTo(EvidenceType.NAME_AND_ADDRESS);
    assertThat(c.check("Zorbex Machines Tichá 1687/1", false)).isNull();
  }

  @Test
  void noAddressOrNoDistinctiveNameMeansNoEvidence() {
    EvidenceChecker noAddr =
        new EvidenceChecker(new CompanyRef("12345678", "Zorbex Machines s.r.o."));
    assertThat(noAddr.nameAndAddress("Zorbex Machines Tichá 1687/1 700 30")).isFalse();
    EvidenceChecker generic =
        new EvidenceChecker(
            new CompanyRef("12345678", "Servis Trade s.r.o.", null, "Tichá", "1", "70030"));
    assertThat(generic.nameAndAddress("Servis Trade Tichá 1 70030")).isFalse();
  }
}
