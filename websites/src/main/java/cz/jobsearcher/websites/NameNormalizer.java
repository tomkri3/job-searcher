package cz.jobsearcher.websites;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Company-name normalisation and domain-label candidate generation. */
public final class NameNormalizer {
  private NameNormalizer() {}

  /** Legal-form token sequences (folded), stripped from the tail of the name. */
  private static final List<List<String>> LEGAL =
      List.of(
          t("spolecnost s rucenim omezenym"),
          t("spol s r o"),
          t("s r o"),
          t("sro"),
          t("akciova spolecnost"),
          t("a s"),
          t("as"),
          t("verejna obchodni spolecnost"),
          t("v o s"),
          t("vos"),
          t("komanditni spolecnost"),
          t("k s"),
          t("ks"),
          t("zapsany spolek"),
          t("z s"),
          t("zs"),
          t("z u"),
          t("zu"),
          t("o p s"),
          t("ops"),
          t("obecne prospesna spolecnost"),
          t("statni podnik"),
          t("s p"),
          t("sp"),
          t("prispevkova organizace"),
          t("p o"),
          t("druzstvo"),
          t("se"),
          t("evropska spolecnost"),
          t("fyzicka osoba"),
          t("gmbh"),
          t("ltd"),
          t("inc"),
          t("llc"),
          t("s a"));

  private static final Set<String> TITLES =
      Set.of(
          "ing", "mgr", "mudr", "judr", "bc", "phd", "csc", "rndr", "mvdr", "prof", "dis", "mba");

  /** First words that are too generic to be a company's own domain. */
  static final Set<String> GENERIC =
      Set.of(
          "ceska",
          "cesky",
          "ceske",
          "czech",
          "mesto",
          "obec",
          "statni",
          "nase",
          "nova",
          "novy",
          "prvni",
          "first",
          "group",
          "holding",
          "trade",
          "servis",
          "service",
          "stavby",
          "agro",
          "spol",
          "spolecnost",
          "podnik",
          "obchodni",
          "firma",
          "centrum",
          "center",
          "international",
          "invest",
          "development",
          "republika",
          "republiky",
          "moravska",
          "slezska",
          "zemedelske",
          "druzstvo",
          "technik",
          "technology",
          "company",
          "dopravni",
          "stavebni",
          "vyrobni");

  private static List<String> t(String s) {
    return List.of(s.split(" "));
  }

  /** Folded words of the name with legal forms and personal titles removed. */
  public static List<String> words(String name) {
    return stripLegal(tokens(name));
  }

  /** Display form for search queries: folded words joined by spaces. */
  public static String searchName(String name) {
    return String.join(" ", words(name));
  }

  /**
   * Ordered, de-duplicated domain labels (no TLD): words joined, words hyphenated, first
   * comma-separated part joined, first two words, first word (if distinctive). At most {@code cap}.
   */
  public static List<String> candidateLabels(String name, int cap) {
    List<String> all = words(name);
    String firstPart = name == null ? "" : name.split(",", 2)[0];
    List<String> part = words(firstPart);
    if (part.isEmpty()) {
      part = all;
    }
    Set<String> out = new LinkedHashSet<>();
    addLabel(out, String.join("", all));
    if (all.size() > 1) {
      addLabel(out, String.join("-", all));
    }
    addLabel(out, String.join("", part));
    if (all.size() > 2) {
      addLabel(out, all.get(0) + all.get(1));
    }
    if (all.size() > 1 && all.get(0).length() >= 4 && !GENERIC.contains(all.get(0))) {
      addLabel(out, all.get(0));
    }
    return out.stream().limit(cap).toList();
  }

  private static void addLabel(Set<String> out, String label) {
    if (label.length() >= 3
        && label.length() <= 63
        && label.matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?")) {
      out.add(label);
    }
  }

  private static List<String> tokens(String name) {
    List<String> out = new ArrayList<>();
    for (String tok : Text.fold(name).split("[^a-z0-9]+")) {
      if (!tok.isEmpty()) {
        out.add(tok);
      }
    }
    return out;
  }

  private static List<String> stripLegal(List<String> in) {
    List<String> w = new ArrayList<>(in);
    // titles anywhere ("Ph.D." arrives as ph, d)
    for (int i = 0; i + 1 < w.size(); i++) {
      if (w.get(i).equals("ph") && w.get(i + 1).equals("d")) {
        w.remove(i + 1);
        w.remove(i);
        i--;
      }
    }
    w.removeIf(TITLES::contains);
    boolean changed = true;
    while (changed && w.size() > 1) {
      changed = false;
      for (List<String> form : LEGAL) {
        int n = form.size();
        if (w.size() > n && w.subList(w.size() - n, w.size()).equals(form)) {
          w.subList(w.size() - n, w.size()).clear();
          changed = true;
          break;
        }
      }
    }
    return w;
  }
}
