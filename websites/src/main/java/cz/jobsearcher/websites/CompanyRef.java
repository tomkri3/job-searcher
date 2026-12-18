package cz.jobsearcher.websites;

/**
 * Company to match.
 *
 * @param ico IČO (8 digits, leading zeros kept)
 * @param name registered name
 * @param municipality municipality of the seat (nullable); ignored when judging name resemblance
 * @param street street of the seat without the number (nullable)
 * @param houseNumber house number(s) as written, e.g. "1687/1" (nullable)
 * @param postalCode PSČ, with or without the space (nullable)
 */
public record CompanyRef(
    String ico,
    String name,
    String municipality,
    String street,
    String houseNumber,
    String postalCode) {

  public CompanyRef(String ico, String name) {
    this(ico, name, null, null, null, null);
  }

  public CompanyRef(String ico, String name, String municipality) {
    this(ico, name, municipality, null, null, null);
  }
}
