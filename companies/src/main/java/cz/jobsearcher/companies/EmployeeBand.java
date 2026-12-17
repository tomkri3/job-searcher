package cz.jobsearcher.companies;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Employee-count band of the RES attribute KATPO (ČSÚ code list 579, "Kategorie počtu
 * zaměstnanců").
 *
 * <p>Source: https://apl2.czso.cz/iSMS/cisdet.jsp?kodcis=579 . RES documentation:
 * https://csu.gov.cz/struktura_vety_res_pro_externi_uzivatele (KATPO = code list 579). Code 000
 * means "not stated"; 110 means "no employees". {@code max == null} means open-ended.
 */
public record EmployeeBand(String code, String label, int min, Integer max) {

  public static final String NOT_STATED = "000";

  private static final List<EmployeeBand> ALL =
      List.of(
          new EmployeeBand("000", "Neuvedeno", 0, null),
          new EmployeeBand("110", "Bez zaměstnanců", 0, 0),
          new EmployeeBand("120", "1 - 5 zaměstnanců", 1, 5),
          new EmployeeBand("130", "6 - 9 zaměstnanců", 6, 9),
          new EmployeeBand("210", "10 - 19 zaměstnanců", 10, 19),
          new EmployeeBand("220", "20 - 24 zaměstnanců", 20, 24),
          new EmployeeBand("230", "25 - 49 zaměstnanců", 25, 49),
          new EmployeeBand("240", "50 - 99 zaměstnanců", 50, 99),
          new EmployeeBand("310", "100 - 199 zaměstnanců", 100, 199),
          new EmployeeBand("320", "200 - 249 zaměstnanců", 200, 249),
          new EmployeeBand("330", "250 - 499 zaměstnanců", 250, 499),
          new EmployeeBand("340", "500 - 999 zaměstnanců", 500, 999),
          new EmployeeBand("410", "1000 - 1499 zaměstnanců", 1000, 1499),
          new EmployeeBand("420", "1500 - 1999 zaměstnanců", 1500, 1999),
          new EmployeeBand("430", "2000 - 2499 zaměstnanců", 2000, 2499),
          new EmployeeBand("440", "2500 - 2999 zaměstnanců", 2500, 2999),
          new EmployeeBand("450", "3000 - 3999 zaměstnanců", 3000, 3999),
          new EmployeeBand("460", "4000 - 4999 zaměstnanců", 4000, 4999),
          new EmployeeBand("470", "5000 - 9999 zaměstnanců", 5000, 9999),
          new EmployeeBand("510", "10 000 a více zaměstnanců", 10000, null));

  private static final Map<String, EmployeeBand> BY_CODE =
      ALL.stream().collect(Collectors.toUnmodifiableMap(EmployeeBand::code, Function.identity()));

  public static List<EmployeeBand> all() {
    return ALL;
  }

  /** Band for a KATPO code; empty or unknown codes map to the "not stated" band. */
  public static EmployeeBand ofCode(String code) {
    return Optional.ofNullable(code).map(String::trim).map(BY_CODE::get).orElse(BY_CODE.get("000"));
  }

  public boolean isNotStated() {
    return NOT_STATED.equals(code);
  }

  /**
   * True if the band can contain a company with at least {@code minEmployees} employees, i.e. its
   * upper bound is open or {@code >= minEmployees}. The "not stated" band never matches. Example:
   * minEmployees 5 includes the 1-5 band (it may hold exactly 5), minEmployees 6 starts at 6-9.
   */
  public boolean reaches(int minEmployees) {
    return !isNotStated() && (max == null || max >= minEmployees);
  }
}
