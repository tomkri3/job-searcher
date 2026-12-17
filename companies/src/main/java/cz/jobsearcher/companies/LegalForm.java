package cz.jobsearcher.companies;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Legal form (FORMA, ČSÚ code list 56, https://apl2.czso.cz/iSMS/cisdet.jsp?kodcis=56). Labels are
 * loaded from the bundled resource {@code legal-forms.csv}.
 */
public final class LegalForm {

  /** Codes for natural persons: 101, 105, 107 (entrepreneurs) and 424 (foreign natural person). */
  private static final Set<String> NATURAL_PERSON = Set.of("101", "105", "107", "424");

  private static final Map<String, String> LABELS = load();

  private LegalForm() {}

  public static String label(String code) {
    return LABELS.getOrDefault(code == null ? "" : code.trim(), "Neznámá právní forma");
  }

  public static boolean isNaturalPerson(String code) {
    return code != null && NATURAL_PERSON.contains(code.trim());
  }

  private static Map<String, String> load() {
    var map = new HashMap<String, String>();
    try (var in = LegalForm.class.getResourceAsStream("legal-forms.csv")) {
      if (in == null) {
        throw new IllegalStateException("legal-forms.csv missing");
      }
      var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
      String line;
      while ((line = reader.readLine()) != null) {
        int i = line.indexOf(';');
        if (i > 0) {
          map.put(line.substring(0, i), line.substring(i + 1));
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return Map.copyOf(map);
  }
}
