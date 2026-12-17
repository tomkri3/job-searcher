package cz.jobsearcher.companies;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResReaderTest {

  private static Path sample() throws Exception {
    return Path.of(ResReaderTest.class.getResource("res-sample.csv").toURI());
  }

  @Test
  void csvReaderHandlesQuotesAndNewlines() throws Exception {
    var r = new CsvReader(new StringReader("a,\"b,\"\"c\"\"\",\n\"x\ny\",,z\r\n\r\nlast"));
    assertThat(r.next()).containsExactly("a", "b,\"c\"", "");
    assertThat(r.next()).containsExactly("x\ny", "", "z");
    assertThat(r.next()).containsExactly("last");
    assertThat(r.next()).isNull();
  }

  @Test
  void bandMapping() {
    assertThat(EmployeeBand.ofCode("130")).extracting("min", "max").containsExactly(6, 9);
    assertThat(EmployeeBand.ofCode("510").max()).isNull();
    assertThat(EmployeeBand.ofCode("").isNotStated()).isTrue();
    assertThat(EmployeeBand.ofCode("999").isNotStated()).isTrue();
    assertThat(EmployeeBand.ofCode("120").reaches(5)).isTrue();
    assertThat(EmployeeBand.ofCode("120").reaches(6)).isFalse();
    assertThat(EmployeeBand.ofCode("110").reaches(1)).isFalse();
    assertThat(EmployeeBand.ofCode("510").reaches(5000)).isTrue();
    assertThat(EmployeeBand.ofCode("000").reaches(0)).isFalse();
  }

  @Test
  void legalForms() {
    assertThat(LegalForm.isNaturalPerson("101")).isTrue();
    assertThat(LegalForm.isNaturalPerson("112")).isFalse();
    assertThat(LegalForm.label("112")).isEqualTo("Společnost s ručením omezeným");
  }

  @Test
  void filtersByDistrictBandAndActive() throws Exception {
    var prague = ResReader.readAll(sample(), CompanyFilter.of(Set.of("CZ0100"), Set.of(), 5));
    assertThat(prague).extracting(Company::ico).containsExactly("00000205", "00000301");
    var c = prague.get(1);
    assertThat(c.name()).isEqualTo("Quote \"Test\" s.r.o.");
    assertThat(c.minEmployees()).isEqualTo(6);
    assertThat(c.maxEmployees()).isEqualTo(9);
    assertThat(c.naturalPerson()).isFalse();
    assertThat(c.addressText()).isEqualTo("Dlouhá 5, 11000 Praha");
    assertThat(c.ruianAddressCode()).isEqualTo("1");
    assertThat(prague.get(0).name()).isEqualTo("Vojenské lesy a statky ČR, s.p.");
    assertThat(prague.get(0).addressText()).isEqualTo("Pod Juliskou 1621/5, 16000 Praha");
  }

  @Test
  void minFiveIncludesLowBandAndNaturalPersons() throws Exception {
    var brno = ResReader.readAll(sample(), CompanyFilter.of(Set.of("CZ0642"), Set.of(), 5));
    assertThat(brno)
        .extracting(Company::ico)
        .containsExactly("00000303", "00000306", "00000401", "00000402", "00000403");
    assertThat(brno.get(0).naturalPerson()).isTrue();
    assertThat(brno.get(0).addressText()).isEqualTo("Údolní 1, 602 00 Brno");
    var six = ResReader.readAll(sample(), CompanyFilter.of(Set.of("CZ0642"), Set.of(), 6));
    assertThat(six)
        .extracting(Company::ico)
        .containsExactly("00000306", "00000401", "00000402", "00000403");
  }

  @Test
  void municipalityFilterAndNotStatedAndLeadingZeros() throws Exception {
    var f = new CompanyFilter(Set.of(), Set.of("582786"), Set.of(), 5, true, true);
    var list = ResReader.readAll(sample(), f);
    assertThat(list).extracting(Company::ico).containsExactly("00000303", "05000304");
    assertThat(list.get(1).name()).isEqualTo("Bez pásma, multi\nline");
    assertThat(list.get(1).katpoCode()).isEqualTo("000");
  }

  @Test
  void municipalityNameFilterIgnoresCaseDiacriticsAndWhitespace() throws Exception {
    var f = CompanyFilter.of(Set.of("CZ0642"), Set.of(), 10).withMunicipalityNames(Set.of(" brno"));
    assertThat(ResReader.readAll(sample(), f))
        .extracting(Company::ico)
        .containsExactly("00000306", "00000401", "00000402");
    var diacritics =
        CompanyFilter.of(Set.of(), Set.of(), 10).withMunicipalityNames(Set.of("SLAPANICE"));
    assertThat(ResReader.readAll(sample(), diacritics))
        .extracting(Company::ico)
        .containsExactly("00000403");
    var codeAndName =
        CompanyFilter.of(Set.of(), Set.of("583001"), 10).withMunicipalityNames(Set.of("Brno"));
    assertThat(ResReader.readAll(sample(), codeAndName))
        .extracting(Company::ico)
        .containsExactly("00000402");
  }

  @Test
  void inactiveIncludedWhenRequested() throws Exception {
    var f = new CompanyFilter(Set.of("CZ0100"), Set.of(), Set.of(), 25, false, false);
    assertThat(ResReader.readAll(sample(), f)).extracting(Company::ico).contains("00000302");
  }

  @Test
  void listFileRoundTrip(@TempDir Path dir) throws Exception {
    List<Company> all = ResReader.readAll(sample(), CompanyFilter.of(Set.of(), Set.of(), 5));
    Path file = dir.resolve("sub/companies.jsonl");
    CompanyListFile.write(file, all);
    assertThat(Files.readAllLines(file)).hasSize(all.size());
    assertThat(CompanyListFile.read(file)).isEqualTo(all);
  }
}
