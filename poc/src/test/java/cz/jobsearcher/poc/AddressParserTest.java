package cz.jobsearcher.poc;

import static org.assertj.core.api.Assertions.assertThat;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.websites.CompanyRef;
import java.util.List;
import org.junit.jupiter.api.Test;

class AddressParserTest {

  @Test
  void streetAndNumber() {
    var p = AddressParser.parse("Dlouhá 2863/17A, 12345 Lhotka nad Řekou", "Lhotka nad Řekou");
    assertThat(p.street()).isEqualTo("Dlouhá");
    assertThat(p.houseNumber()).isEqualTo("2863/17A");
    p = AddressParser.parse("Nová třída 705/78, 12345 Lhotka nad Řekou", "Lhotka nad Řekou");
    assertThat(p.street()).isEqualTo("Nová třída");
    assertThat(p.houseNumber()).isEqualTo("705/78");
  }

  @Test
  void townAndNumberOnlyHasNoStreet() {
    var p = AddressParser.parse("Lhotka 12, 12345 Lhotka", "Lhotka");
    assertThat(p.street()).isNull();
    assertThat(p.houseNumber()).isEqualTo("12");
    p = AddressParser.parse("123, 12345 Town", "Town");
    assertThat(p.street()).isNull();
    assertThat(p.houseNumber()).isEqualTo("123");
  }

  @Test
  void noNumberAndBlank() {
    var p = AddressParser.parse("Na Návsi, 12345 Lhotka nad Řekou", "Lhotka nad Řekou");
    assertThat(p.street()).isEqualTo("Na Návsi");
    assertThat(p.houseNumber()).isNull();
    assertThat(AddressParser.parse(null, null)).isEqualTo(new AddressParser.Parts(null, null));
    assertThat(AddressParser.parse(" ", "X")).isEqualTo(new AddressParser.Parts(null, null));
  }

  private static Company company(boolean natural, String katpo) {
    return new Company(
        "00000001",
        "Jan Novák",
        "101",
        "Fyzická osoba",
        natural,
        katpo,
        0,
        null,
        "",
        "",
        "",
        "Lhotka nad Řekou",
        "Dlouhá 12, 12345 Lhotka nad Řekou",
        "12345",
        "");
  }

  @Test
  void refCarriesAddressPartsForNaturalPersonToo() {
    CompanyRef r = CompanyRefs.of(company(true, "130"), "Jan Novák");
    assertThat(r.municipality()).isEqualTo("Lhotka nad Řekou");
    assertThat(r.street()).isEqualTo("Dlouhá");
    assertThat(r.houseNumber()).isEqualTo("12");
    assertThat(r.postalCode()).isEqualTo("12345");
  }

  @Test
  void searchEligibility() {
    assertThat(CompanyRefs.searchEligible(company(false, "210"), 10, true)).isTrue(); // 10-19
    assertThat(CompanyRefs.searchEligible(company(false, "130"), 10, true)).isFalse(); // 6-9
    assertThat(CompanyRefs.searchEligible(company(true, "210"), 10, true)).isFalse();
    assertThat(CompanyRefs.searchEligible(company(true, "210"), 10, false)).isTrue();
  }

  @Test
  void domainIndexSourceGivesCandidatesForDistinctiveName() {
    var ref = new CompanyRef("00000001", "Jeřábynovotný s.r.o.");
    var other = new CompanyRef("00000002", "Zcela jiná firma s.r.o.");
    var src =
        FreeSources.domainIndex(List.of(ref, other), List.of("jerabynovotny.cz", "unrelated.cz"));
    assertThat(src.name()).isEqualTo("cz-domains");
    assertThat(src.candidates(ref)).contains("jerabynovotny.cz");
    assertThat(src.candidates(other)).doesNotContain("unrelated.cz");
    assertThat(FreeSources.domainIndex(List.of(ref), List.of()).candidates(ref)).isEmpty();
  }
}
