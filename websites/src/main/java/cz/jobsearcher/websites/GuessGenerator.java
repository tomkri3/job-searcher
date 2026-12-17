package cz.jobsearcher.websites;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ordered, capped list of guessed domains for a company. */
final class GuessGenerator {
  private GuessGenerator() {}

  /** A guessed domain; {@code fallback} marks the non-.cz fallback TLDs. */
  record Guess(String domain, boolean fallback) {}

  private static final Pattern EMBEDDED =
      Pattern.compile(
          "(?<![a-z0-9.-])([a-z0-9][a-z0-9-]*(?:\\.[a-z0-9-]+)*\\.(?:com|cz|eu|net|org|info|biz|io|sk))(?![a-z0-9])");
  private static final Pattern STREET_SEGMENT =
      Pattern.compile("^([a-z][a-z .'-]*?)\\s+\\d[0-9a-z/]*$");
  private static final List<String[]> SCHOOLS =
      List.of(
          new String[] {"zakladni umelecka skola", "zus"},
          new String[] {"zakladni skola", "zs"},
          new String[] {"materska skola", "ms"},
          new String[] {"stredni skola", "ss"},
          new String[] {"gymnazium", "gym"});

  /**
   * Order: domain embedded in the name, name-derived .cz labels, school patterns, name +
   * municipality, acronym; then fallback TLDs for the top labels. Duplicates removed.
   */
  static List<Guess> guesses(CompanyRef c, MatcherConfig cfg) {
    Set<String> out = new LinkedHashSet<>();
    String folded = Text.fold(c.name());
    Matcher m = EMBEDDED.matcher(folded);
    while (m.find()) {
      String d = m.group(1);
      if (d.length() >= 6) {
        out.add(d);
      }
    }
    List<String> core = NameNormalizer.candidateLabels(c.name(), 5);
    core.forEach(l -> out.add(l + ".cz"));
    schoolLabels(c, folded).forEach(l -> out.add(l + ".cz"));
    municipalityLabels(c).forEach(l -> out.add(l + ".cz"));
    String acr = NameSimilarity.acronym(c);
    if (!acr.isEmpty()) {
      out.add(acr + ".cz");
    }
    List<Guess> result = new ArrayList<>();
    for (String d : out.stream().limit(cfg.maxGuesses()).toList()) {
      result.add(new Guess(d, false));
    }
    Set<String> extra = new LinkedHashSet<>();
    for (String label : core.stream().limit(cfg.fallbackLabelCount()).toList()) {
      for (String tld : cfg.fallbackTlds()) {
        extra.add(label + "." + tld);
      }
    }
    for (String d : extra) {
      if (result.stream().noneMatch(g -> g.domain().equals(d))) {
        result.add(new Guess(d, true));
      }
    }
    return result;
  }

  private static List<String> municipalityLabels(CompanyRef c) {
    Set<String> town = NameSimilarity.townTokens(c.municipality());
    if (town.isEmpty()) {
      return List.of();
    }
    List<String> words = NameNormalizer.words(c.name());
    if (words.containsAll(town)) {
      return List.of();
    }
    List<String> rest = words.stream().filter(w -> !town.contains(w)).toList();
    if (rest.isEmpty()) {
      return List.of();
    }
    List<String> townWords =
        java.util.Arrays.stream(Text.fold(c.municipality()).split("[^a-z0-9]+"))
            .filter(t -> t.length() >= 3)
            .toList();
    List<String> all = new ArrayList<>(rest);
    all.addAll(townWords);
    return validLabels(String.join("", all), String.join("-", all));
  }

  private static List<String> schoolLabels(CompanyRef c, String foldedName) {
    String prefix = null;
    String lead = foldedName.replaceAll("[^a-z0-9]+", " ").trim();
    for (String[] s : SCHOOLS) {
      if (lead.startsWith(s[0])) {
        prefix = s[1];
        break;
      }
    }
    if (prefix == null) {
      return List.of();
    }
    String street = streetOf(c);
    if (street == null) {
      return List.of();
    }
    List<String> words = List.of(street.split(" "));
    return validLabels(prefix + String.join("", words), prefix + "-" + String.join("-", words));
  }

  /** Street (folded, words separated by spaces) from the address field or from a name segment. */
  private static String streetOf(CompanyRef c) {
    if (c.street() != null && !c.street().isBlank()) {
      return cleanStreet(Text.fold(c.street()));
    }
    for (String seg : c.name().split(",")) {
      Matcher m = STREET_SEGMENT.matcher(Text.fold(seg).trim());
      if (m.matches()) {
        return cleanStreet(m.group(1));
      }
    }
    return null;
  }

  private static String cleanStreet(String s) {
    String t = s.replaceAll("^(ulice|ul)\\b\\.?\\s*", "").replaceAll("[^a-z0-9]+", " ").trim();
    return t.isEmpty() ? null : t;
  }

  private static List<String> validLabels(String... labels) {
    List<String> out = new ArrayList<>();
    for (String l : labels) {
      if (l.length() >= 3 && l.length() <= 63 && l.matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?")) {
        out.add(l);
      }
    }
    return out;
  }
}
