package cz.jobsearcher.poc;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits a RES address text such as "Street 1687/1, 70200 Town" into street and house number. */
public final class AddressParser {

  /** Street (nullable) and house number (nullable) of a seat address. */
  public record Parts(String street, String houseNumber) {}

  private static final Pattern NUMBER = Pattern.compile("(\\d+[a-zA-Z]?(?:/\\d+[a-zA-Z]?)?)$");

  private AddressParser() {}

  /**
   * Takes the part before the first comma; the trailing token that looks like a house number
   * ("1687/1", "12", "2863/17A") is the number, the rest is the street. When the rest is empty or
   * only repeats the municipality (a village address like "Town 123"), the street is null.
   */
  public static Parts parse(String addressText, String municipality) {
    if (addressText == null || addressText.isBlank()) {
      return new Parts(null, null);
    }
    String first = addressText.split(",", 2)[0].strip();
    String number = null;
    String street = first;
    Matcher m = NUMBER.matcher(first);
    if (m.find() && (m.start() == 0 || Character.isWhitespace(first.charAt(m.start() - 1)))) {
      number = m.group(1);
      street = first.substring(0, m.start()).strip();
    }
    if (street.isEmpty() || sameName(street, municipality)) {
      street = null;
    }
    return new Parts(street, number);
  }

  private static boolean sameName(String a, String b) {
    return b != null
        && java.text.Normalizer.normalize(a, java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "")
            .toLowerCase(Locale.ROOT)
            .equals(
                java.text.Normalizer.normalize(b, java.text.Normalizer.Form.NFD)
                    .replaceAll("\\p{M}+", "")
                    .toLowerCase(Locale.ROOT));
  }
}
