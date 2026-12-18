package cz.jobsearcher.jobs;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import javax.sql.DataSource;

/**
 * Employer names for matching: a name folded to lower case without diacritics, punctuation and
 * legal-form suffixes, and an index from such names to the IČO of the {@code company} table. A name
 * that belongs to two different companies matches none.
 */
public final class EmployerNames {
  private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

  /** Legal-form suffixes as token sequences ("s.r.o." is s, r, o), longest first. */
  private static final List<List<String>> SUFFIXES =
      List.of(
          List.of("spol", "s", "r", "o"),
          List.of("spol", "sro"),
          List.of("o", "p", "s"),
          List.of("v", "o", "s"),
          List.of("s", "r", "o"),
          List.of("sro"),
          List.of("a", "s"),
          List.of("k", "s"),
          List.of("z", "s"),
          List.of("s", "p"),
          List.of("z", "u"));

  private final Map<String, String> byName;

  private EmployerNames(Map<String, String> byName) {
    this.byName = byName;
  }

  /**
   * The name without legal form and punctuation, folded, tokens joined by one space. Empty for
   * null. A name made only of a legal form is kept whole.
   */
  public static String normalise(String name) {
    if (name == null) {
      return "";
    }
    String folded = NON_ALNUM.matcher(Text.fold(name)).replaceAll(" ").strip();
    if (folded.isEmpty()) {
      return "";
    }
    List<String> tokens = new ArrayList<>(Arrays.asList(folded.split(" ")));
    boolean stripped = true;
    while (stripped && tokens.size() > 1) {
      stripped = false;
      for (List<String> suffix : SUFFIXES) {
        int from = tokens.size() - suffix.size();
        if (from >= 1 && tokens.subList(from, tokens.size()).equals(suffix)) {
          tokens.subList(from, tokens.size()).clear();
          stripped = true;
          break;
        }
      }
    }
    return String.join(" ", tokens);
  }

  /** An index over every {@code company} row. */
  public static EmployerNames load(DataSource ds) throws SQLException {
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("select ico, name from company")) {
      var map = new HashMap<String, String>();
      var ambiguous = new HashSet<String>();
      while (rs.next()) {
        String n = normalise(rs.getString(2));
        if (n.isEmpty()) {
          continue;
        }
        String ico = rs.getString(1).strip();
        String old = map.putIfAbsent(n, ico);
        if (old != null && !old.equals(ico)) {
          ambiguous.add(n);
        }
      }
      ambiguous.forEach(map::remove);
      return new EmployerNames(Map.copyOf(map));
    }
  }

  /** An index over the given IČO to name pairs (tests). */
  public static EmployerNames of(Map<String, String> icoToName) {
    var map = new HashMap<String, String>();
    Set<String> ambiguous = new HashSet<>();
    icoToName.forEach((ico, name) -> {
      String n = normalise(name);
      if (!n.isEmpty()) {
        String old = map.putIfAbsent(n, ico);
        if (old != null && !old.equals(ico)) {
          ambiguous.add(n);
        }
      }
    });
    ambiguous.forEach(map::remove);
    return new EmployerNames(Map.copyOf(map));
  }

  /** The IČO of the one company with this name, or empty (no match or several). */
  public Optional<String> ico(String employerName) {
    String n = normalise(employerName);
    return n.isEmpty() ? Optional.empty() : Optional.ofNullable(byName.get(n));
  }
}
