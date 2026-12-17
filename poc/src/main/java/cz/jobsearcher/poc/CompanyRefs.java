package cz.jobsearcher.poc;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.EmployeeBand;
import cz.jobsearcher.websites.CompanyRef;

/** Builds matcher input from RES companies. */
public final class CompanyRefs {
  private CompanyRefs() {}

  /** A reference with municipality, street, house number and postal code taken from RES. */
  public static CompanyRef of(Company c, String name) {
    String municipality =
        c.municipalityName() == null || c.municipalityName().isBlank()
            ? null
            : c.municipalityName();
    AddressParser.Parts p = AddressParser.parse(c.addressText(), municipality);
    String psc = c.postalCode() == null || c.postalCode().isBlank() ? null : c.postalCode().strip();
    return new CompanyRef(c.ico(), name, municipality, p.street(), p.houseNumber(), psc);
  }

  /** Whether a live search may be spent on this company. */
  public static boolean searchEligible(Company c, int minEmployees, boolean skipNaturalPersons) {
    return EmployeeBand.ofCode(c.katpoCode()).min() >= minEmployees
        && !(skipNaturalPersons && c.naturalPerson());
  }
}
