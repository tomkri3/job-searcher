package cz.jobsearcher.jobs;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Text folding for merge keys and the privacy scrub of free text. */
public final class Text {
  private Text() {}

  private static final Pattern MFD =
      Pattern.compile("\\(\\s*[mfwzdx]\\s*/\\s*[mfwzdx](?:\\s*/\\s*[mfwzdx])?\\s*\\)");
  // word/word where the second repeats the start of the first: "pracovnik/pracovnice"
  private static final Pattern PAIR = Pattern.compile("([a-z0-9]{4,})\\s*/\\s*([a-z0-9]+)");
  // short gender suffix glued to a word: "ucitel/ka", "ucitel(ka)", "pomocny/a"
  private static final Pattern SUFFIX =
      Pattern.compile(
          "(?<=[a-z0-9])(?:\\s?/\\s?[a-z]{1,4}|\\(\\s?[a-z]{1,4}\\s?\\)"
              + "|\\s\\(\\s?(?:ka|ce|ice|yne|ova|na|ni|ky|ra|a)\\s?\\))(?![a-z0-9])");
  private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

  private static final Pattern EMAIL = Pattern.compile("[\\w.+%-]+@[\\w-]+(?:\\.[\\w-]+)+");
  private static final Pattern PHONE =
      Pattern.compile(
          "\\+\\d[\\d .-]{7,}\\d"
              + "|(?<!\\d)(?:00\\d{3}[ .-]?)?(?:\\d{3}[ .-]\\d{3}[ .-]\\d{3}|(?:\\d[ .]?){8}\\d)(?!\\d)");
  private static final String[] CONTACT_LINE_PREFIXES = {
    "kontakt", "prvni kontakt", "e-mail", "email", "e mail", "tel"
  };

  /** Lower case, no diacritics. */
  public static String fold(String s) {
    return Normalizer.normalize(s, Normalizer.Form.NFD)
        .replaceAll("\\p{M}+", "")
        .toLowerCase(Locale.ROOT);
  }

  /**
   * The title folded for deduplication: lower case, no diacritics, gender suffixes ("/ka", "(ka)",
   * "/ice", "/pracovnice") and punctuation removed, whitespace collapsed. Null gives "".
   */
  public static String titleNorm(String title) {
    if (title == null) {
      return "";
    }
    String s = fold(title);
    s = MFD.matcher(s).replaceAll(" ");
    s = SUFFIX.matcher(s).replaceAll("");
    Matcher m = PAIR.matcher(s);
    s =
        m.replaceAll(r -> {
          String x = r.group(1);
          String y = r.group(2);
          int n = Math.min(4, x.length());
          return y.startsWith(x.substring(0, n)) ? x : x + " " + y;
        });
    return NON_ALNUM.matcher(s).replaceAll(" ").trim();
  }

  /** Removes e-mail addresses and phone numbers from a string. */
  public static String stripContacts(String s) {
    return PHONE.matcher(EMAIL.matcher(s).replaceAll("")).replaceAll("");
  }

  /**
   * Description scrub: drops lines that start with a contact word (kontakt, prvni kontakt, e-mail,
   * tel/telefon; case and diacritics ignored), then removes e-mail addresses and phone numbers.
   */
  public static String scrubDescription(String s) {
    if (s == null) {
      return null;
    }
    var sb = new StringBuilder();
    for (String line : s.split("\\R", -1)) {
      String f = fold(line).replaceFirst("^[\\s\\-*\\u2022\\u2013]+", "");
      boolean contact = false;
      for (String p : CONTACT_LINE_PREFIXES) {
        if (f.startsWith(p)) {
          contact = true;
          break;
        }
      }
      if (!contact) {
        if (!sb.isEmpty()) {
          sb.append('\n');
        }
        sb.append(stripContacts(line));
      }
    }
    return sb.toString();
  }
}
