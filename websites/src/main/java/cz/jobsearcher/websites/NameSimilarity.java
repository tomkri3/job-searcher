package cz.jobsearcher.websites;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Does a registrable domain look like it belongs to a company with this name? */
public final class NameSimilarity {
  private NameSimilarity() {}

  private static final int MIN_TOKEN = 4;
  private static final Set<String> STOP_LETTERS =
      Set.of("a", "v", "s", "z", "k", "o", "u", "na", "ve");

  /** Name tokens (&gt;= 4 chars) that are not legal-form, generic, numeric or the town. */
  public static List<String> distinctiveTokens(CompanyRef c) {
    Set<String> town = townTokens(c.municipality());
    List<String> out = new ArrayList<>();
    for (String w : NameNormalizer.words(c.name())) {
      if (w.length() >= MIN_TOKEN
          && !w.chars().allMatch(Character::isDigit)
          && !NameNormalizer.GENERIC.contains(w)
          && !town.contains(w)) {
        out.add(w);
      }
    }
    return out;
  }

  /**
   * Initials of the distinctive words (legal-form, generic, filler and town words skipped); empty
   * if under 3 letters.
   */
  public static String acronym(CompanyRef c) {
    Set<String> town = townTokens(c.municipality());
    StringBuilder sb = new StringBuilder();
    for (String w : NameNormalizer.words(c.name())) {
      if (w.length() >= 2
          && !STOP_LETTERS.contains(w)
          && !NameNormalizer.GENERIC.contains(w)
          && !town.contains(w)) {
        sb.append(w.charAt(0));
      }
    }
    return sb.length() >= 3 ? sb.toString() : "";
  }

  /**
   * True if the first label of the registrable domain contains a distinctive name token, equals the
   * acronym, or equals one of the name-derived domain guesses.
   */
  public static boolean resembles(String registrableDomain, CompanyRef c) {
    if (registrableDomain == null) {
      return false;
    }
    String label = registrableDomain.toLowerCase().split("\\.")[0].replace("-", "");
    if (label.isEmpty()) {
      return false;
    }
    for (String t : distinctiveTokens(c)) {
      if (label.contains(t)) {
        return true;
      }
    }
    String acr = acronym(c);
    if (!acr.isEmpty() && (label.equals(acr) || (acr.length() >= 4 && label.contains(acr)))) {
      return true;
    }
    for (String g : NameNormalizer.candidateLabels(c.name(), 5)) {
      if (g.replace("-", "").equals(label) && !townTokens(c.municipality()).contains(label)) {
        return true;
      }
    }
    return false;
  }

  static Set<String> townTokens(String municipality) {
    if (municipality == null || municipality.isBlank()) {
      return Set.of();
    }
    Set<String> out = new java.util.HashSet<>();
    for (String t : Text.fold(municipality).split("[^a-z0-9]+")) {
      if (t.length() >= 3) {
        out.add(t);
      }
    }
    return out;
  }
}
