package cz.jobsearcher.jobs.boards;

import cz.jobsearcher.jobs.Area;
import cz.jobsearcher.jobs.Text;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Maps the locality text of a board ("Town", "Town - Part", "Town-Part", "Town 3") to the code of
 * an area municipality. Built from the municipality names and codes of the {@link Area}; the names
 * come from the private configuration, so nothing about the real area is in the code.
 *
 * <p>Case, diacritics, dashes and white space do not matter. A town part is dropped by matching the
 * longest known name as a prefix that ends at a separator (space, hyphen, comma, slash), so a name
 * that itself contains a hyphen ("Horní-Dolní") is never split, while "Testov - Střed" gives
 * "Testov". A name that two area codes share is ambiguous and maps to nothing.
 */
public final class Localities {
  private static final Pattern DASHES = Pattern.compile("[\\u2010-\\u2015\\u2212]");
  private static final Pattern AROUND_HYPHEN = Pattern.compile("\\s*-\\s*");
  private static final Pattern SPACES = Pattern.compile("\\s+");
  private static final String SEPARATORS = " -,/";

  /** Normalised name to code. */
  private final Map<String, String> byName;

  private final int longest;

  public Localities(Area area) {
    this(area.municipalityNames(), area.municipalityCodes());
  }

  /**
   * @param names display name by municipality code
   * @param inArea the codes of the area; names of other codes are ignored
   */
  public Localities(Map<String, String> names, Set<String> inArea) {
    Map<String, String> map = new HashMap<>();
    Set<String> ambiguous = new HashSet<>();
    int max = 0;
    for (var e : names.entrySet()) {
      if (!inArea.contains(e.getKey()) || e.getValue() == null) {
        continue;
      }
      String n = normalise(e.getValue());
      if (n.isEmpty()) {
        continue;
      }
      String old = map.putIfAbsent(n, e.getKey());
      if (old != null && !old.equals(e.getKey())) {
        ambiguous.add(n);
      }
      max = Math.max(max, n.length());
    }
    ambiguous.forEach(map::remove);
    this.byName = Map.copyOf(map);
    this.longest = max;
  }

  /** The area municipality code of a locality text, or empty. */
  public Optional<String> code(String locality) {
    if (locality == null || byName.isEmpty()) {
      return Optional.empty();
    }
    String s = normalise(locality);
    for (int end = Math.min(s.length(), longest); end > 0; end--) {
      if (end < s.length() && SEPARATORS.indexOf(s.charAt(end)) < 0) {
        continue;
      }
      String code = byName.get(s.substring(0, end));
      if (code != null) {
        return Optional.of(code);
      }
    }
    return Optional.empty();
  }

  /** True when the locality text lies in the area. */
  public boolean inArea(String locality) {
    return code(locality).isPresent();
  }

  static String normalise(String s) {
    String t = DASHES.matcher(Text.fold(s)).replaceAll("-");
    t = SPACES.matcher(t.strip()).replaceAll(" ");
    return AROUND_HYPHEN.matcher(t).replaceAll("-");
  }
}
