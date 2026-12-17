package cz.jobsearcher.websites;

import java.util.List;
import java.util.regex.Pattern;

/** Decides whether a page's text identifies the company: by IČO, or by name plus address. */
final class EvidenceChecker {
  private final CompanyRef company;
  private final List<String> stems;
  private final Pattern streetAndNumber;
  private final Pattern psc;

  EvidenceChecker(CompanyRef company) {
    this.company = company;
    this.stems =
        NameSimilarity.distinctiveTokens(company).stream().map(EvidenceChecker::stem).toList();
    this.streetAndNumber = streetAndNumber(company);
    this.psc = psc(company.postalCode());
  }

  /** IČO evidence first; name-and-address only when {@code allowNameAddress}. Null if none. */
  EvidenceType check(String text, boolean allowNameAddress) {
    if (IcoDetector.matches(text, company.ico())) {
      return EvidenceType.ICO;
    }
    if (allowNameAddress && nameAndAddress(text)) {
      return EvidenceType.NAME_AND_ADDRESS;
    }
    return null;
  }

  boolean nameAndAddress(String text) {
    if (stems.isEmpty() || (streetAndNumber == null && psc == null)) {
      return false;
    }
    String t = Text.fold(text).replaceAll("\\s+", " ");
    for (String s : stems) {
      if (!Pattern.compile("(?<![a-z0-9])" + Pattern.quote(s)).matcher(t).find()) {
        return false;
      }
    }
    return (streetAndNumber != null && streetAndNumber.matcher(t).find())
        || (psc != null && psc.matcher(t).find());
  }

  /** Prefix that survives Czech inflection. */
  private static String stem(String token) {
    int n = token.length();
    return n >= 7 ? token.substring(0, n - 2) : n >= 5 ? token.substring(0, n - 1) : token;
  }

  private static Pattern streetAndNumber(CompanyRef c) {
    if (c.street() == null
        || c.street().isBlank()
        || c.houseNumber() == null
        || c.houseNumber().isBlank()) {
      return null;
    }
    String street = Text.fold(c.street()).replaceAll("^(ulice|ul)\\b\\.?\\s*", "").trim();
    String number = Text.fold(c.houseNumber()).replaceAll("\\s+", "");
    if (street.isEmpty() || number.isEmpty()) {
      return null;
    }
    String num = Pattern.quote(number).replace("/", "\\E\\s*/\\s*\\Q");
    String st = Pattern.quote(street.replaceAll("\\s+", " ")).replace(" ", "\\E\\s+\\Q");
    return Pattern.compile(
        st + "[^a-z0-9]{0,6}(?:c\\. ?p\\. ?|cp ?)?[^a-z0-9]{0,3}(?<![0-9])" + num + "(?![0-9])");
  }

  private static Pattern psc(String postalCode) {
    if (postalCode == null) {
      return null;
    }
    String d = postalCode.replaceAll("\\D", "");
    if (d.length() != 5) {
      return null;
    }
    return Pattern.compile("(?<![0-9])" + d.substring(0, 3) + " ?" + d.substring(3) + "(?![0-9])");
  }
}
