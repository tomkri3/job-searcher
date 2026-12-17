package cz.jobsearcher.websites;

import java.text.Normalizer;
import java.util.Locale;

final class Text {
  private Text() {}

  /** Lowercase, diacritics stripped, non-breaking spaces turned into plain spaces. */
  static String fold(String s) {
    if (s == null) {
      return "";
    }
    String n = Normalizer.normalize(s.replace(' ', ' '), Normalizer.Form.NFD);
    return n.replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
  }
}
