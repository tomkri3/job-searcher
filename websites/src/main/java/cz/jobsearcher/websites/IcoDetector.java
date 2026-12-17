package cz.jobsearcher.websites;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds a given IČO (exact 8 digits) in page text, labelled as IČO / Company ID, or as DIČ. */
public final class IcoDetector {
  private IcoDetector() {}

  private static final Pattern LABEL =
      Pattern.compile(
          "(?<![a-z0-9])(?:ico|ic|identifikacni cislo(?: organizace| osoby| firmy)?"
              + "|company (?:id|no|number|reg(?:istration)? (?:no|number))"
              + "|registration (?:no|number)|reg\\.? ?(?:no|number)|id no)"
              + "(?![a-z0-9])(?:\\s*/\\s*dic)?[\\s:.#\\-–]{0,4}");
  private static final Pattern DIGIT_GROUPS = Pattern.compile("\\d+(?: \\d+)*");
  private static final Pattern DIC = Pattern.compile("(?<![a-z0-9])cz ?(\\d+)(?![0-9])");

  public static boolean matches(String text, String ico) {
    String t = Text.fold(text).replaceAll("\\s+", " ");
    return matchesLabelled(t, ico) || matchesDic(t, ico);
  }

  /** Distinct 8-digit values that directly follow an IČO-style label. */
  public static java.util.Set<String> labelledIcos(String text) {
    String t = Text.fold(text).replaceAll("\\s+", " ");
    java.util.Set<String> out = new java.util.LinkedHashSet<>();
    Matcher m = LABEL.matcher(t);
    int from = 0;
    while (m.find(from)) {
      from = m.end();
      Matcher d = DIGIT_GROUPS.matcher(t);
      d.region(m.end(), t.length());
      if (d.lookingAt()) {
        StringBuilder acc = new StringBuilder();
        for (String g : d.group().split(" ")) {
          acc.append(g);
          if (acc.length() == 8) {
            out.add(acc.toString());
            break;
          }
          if (acc.length() > 8) {
            break;
          }
        }
      }
    }
    return out;
  }

  private static boolean matchesLabelled(String t, String ico) {
    Matcher m = LABEL.matcher(t);
    int from = 0;
    while (m.find(from)) {
      from = m.end();
      Matcher d = DIGIT_GROUPS.matcher(t);
      d.region(m.end(), t.length());
      if (d.lookingAt()) {
        String stripped = ico.replaceFirst("^0+", "");
        boolean strippable = !stripped.isEmpty() && !stripped.equals(ico);
        StringBuilder acc = new StringBuilder();
        for (String g : d.group().split(" ")) {
          acc.append(g);
          String a = acc.toString();
          if (a.equals(ico) || (strippable && a.equals(stripped))) {
            return true;
          }
          if (acc.length() >= 8) {
            break;
          }
        }
      }
    }
    return false;
  }

  private static boolean matchesDic(String t, String ico) {
    Matcher m = DIC.matcher(t);
    while (m.find()) {
      if (m.group(1).equals(ico)) {
        return true;
      }
    }
    return false;
  }
}
