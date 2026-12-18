package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class CzechTest {
  private static final String NB = "\u00a0";

  @Test
  void newOffersPlural() {
    assertThat(Czech.newOffers(0)).isEqualTo("0 nových nabídek");
    assertThat(Czech.newOffers(1)).isEqualTo("1 nová nabídka");
    assertThat(Czech.newOffers(2)).isEqualTo("2 nové nabídky");
    assertThat(Czech.newOffers(4)).isEqualTo("4 nové nabídky");
    assertThat(Czech.newOffers(5)).isEqualTo("5 nových nabídek");
    assertThat(Czech.newOffers(21)).isEqualTo("21 nových nabídek");
  }

  @Test
  void vacanciesPlural() {
    assertThat(Czech.vacancies(1)).isEqualTo("1 volné místo");
    assertThat(Czech.vacancies(3)).isEqualTo("3 volná místa");
    assertThat(Czech.vacancies(7)).isEqualTo("7 volných míst");
  }

  @Test
  void wageFormats() {
    assertThat(Czech.wage(new BigDecimal("52000"), new BigDecimal("52000"), "month"))
        .isEqualTo("52" + NB + "000" + NB + "Kč");
    assertThat(Czech.wage(new BigDecimal("52000.00"), new BigDecimal("52000"), "month"))
        .isEqualTo("52" + NB + "000" + NB + "Kč");
    assertThat(Czech.wage(new BigDecimal("30000"), null, "month"))
        .isEqualTo("od 30" + NB + "000" + NB + "Kč");
    assertThat(Czech.wage(new BigDecimal("24900"), new BigDecimal("30000"), "month"))
        .isEqualTo("24" + NB + "900–30" + NB + "000" + NB + "Kč");
    assertThat(Czech.wage(new BigDecimal("148.30"), null, "hour"))
        .isEqualTo("od 148,3" + NB + "Kč/hod");
    assertThat(Czech.wage(null, null, "month")).isNull();
    assertThat(Czech.number(new BigDecimal("1234567"))).isEqualTo("1" + NB + "234" + NB + "567");
    assertThat(Czech.number(new BigDecimal("100"))).isEqualTo("100");
  }

  @Test
  void monthlyWageUsesTheLargerValueAndHourlyConversion() {
    assertThat(Czech.monthlyMax(new BigDecimal("100"), new BigDecimal("150"), "hour"))
        .isEqualByComparingTo(BigDecimal.valueOf(150L * Czech.HOURS_PER_MONTH));
    assertThat(Czech.monthlyMax(null, new BigDecimal("20000"), "month"))
        .isEqualByComparingTo("20000");
    assertThat(Czech.monthlyMax(null, null, "month")).isNull();
  }

  @Test
  void dates() {
    assertThat(Czech.shortDate(LocalDate.parse("2026-11-09"))).isEqualTo("9. 11.");
    assertThat(Czech.longDate(LocalDate.parse("2026-03-23"))).isEqualTo("23. 3. 2026");
    assertThat(Czech.monthYear(LocalDate.parse("2026-03-23"))).isEqualTo("března 2026");
  }

  @Test
  void codesHaveWords() {
    assertThat(Codes.education("bakal")).isEqualTo("vysokoškolské (bakalář)");
    assertThat(Codes.education("zaklPraktSkol")).isEqualTo("základní");
    assertThat(Codes.contracts(java.util.List.of("plny", "dpp"))).isEqualTo("plný úvazek, DPP");
    assertThat(Codes.shift("jednoSm")).isEqualTo("jedna směna");
    assertThat(Codes.shift("neurceno")).isNull();
  }
}
