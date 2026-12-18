package cz.jobsearcher.app.ui;

import java.util.Arrays;
import java.util.regex.Pattern;

/** Display format of a workplace address. */
final class Address {
  private Address() {}

  private static final Pattern DANGLING_SLASH = Pattern.compile("\s*/\s*(?=,|$)");

  /** "Lidická 326/, 73581" and "Bohumín" become "Lidická 326, 735 81 Bohumín". */
  static String format(String street, String postalCode, String town) {
    String s = street == null ? "" : DANGLING_SLASH.matcher(street.strip()).replaceAll("").strip();
    String psc = postalCode == null ? "" : postalCode.strip();
    if (psc.matches("[0-9]{5}")) {
      psc = psc.substring(0, 3) + " " + psc.substring(3);
    }
    String place = Czech.join(" ", Arrays.asList(psc, town == null ? "" : town.strip()));
    return Czech.join(", ", Arrays.asList(s, place));
  }
}
