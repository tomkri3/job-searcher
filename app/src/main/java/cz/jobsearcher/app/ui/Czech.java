package cz.jobsearcher.app.ui;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

/** Czech wording and number formats of the UI. */
final class Czech {
  private Czech() {}

  /** Hours of a working month, to turn hourly wages into monthly ones. */
  static final int HOURS_PER_MONTH = 160;

  private static final String NBSP = " ";
  private static final String[] MONTHS_GENITIVE = {
    "ledna",
    "února",
    "března",
    "dubna",
    "května",
    "června",
    "července",
    "srpna",
    "září",
    "října",
    "listopadu",
    "prosince"
  };

  /** 1 gives {@code one}, 2 to 4 {@code few}, anything else {@code many}. */
  static String plural(long n, String one, String few, String many) {
    if (n == 1) {
      return one;
    }
    return n >= 2 && n <= 4 ? few : many;
  }

  /** "1 nová nabídka", "3 nové nabídky", "5 nových nabídek". */
  static String newOffers(long n) {
    return n + " " + plural(n, "nová nabídka", "nové nabídky", "nových nabídek");
  }

  /** "1 volné místo", "3 volná místa", "5 volných míst". */
  static String vacancies(long n) {
    return n + " " + plural(n, "volné místo", "volná místa", "volných míst");
  }

  /** "9. 11." */
  static String shortDate(LocalDate d) {
    return d == null ? "" : d.getDayOfMonth() + ". " + d.getMonthValue() + ".";
  }

  static String shortDate(Instant i, ZoneId zone) {
    return shortDate(i.atZone(zone).toLocalDate());
  }

  /** "9. 11. 2026" */
  static String longDate(LocalDate d) {
    return d == null ? "neuvedeno" : shortDate(d) + " " + d.getYear();
  }

  /** "března 2026" */
  static String monthYear(LocalDate d) {
    return MONTHS_GENITIVE[d.getMonthValue() - 1] + " " + d.getYear();
  }

  /** 52000 gives "52 000" (no-break spaces), 148.30 gives "148,3". */
  static String number(BigDecimal n) {
    BigDecimal v = n.stripTrailingZeros();
    if (v.scale() < 0) {
      v = v.setScale(0);
    }
    String s = v.toPlainString();
    String intPart = s;
    String frac = "";
    int dot = s.indexOf('.');
    if (dot >= 0) {
      intPart = s.substring(0, dot);
      frac = "," + s.substring(dot + 1);
    }
    var sb = new StringBuilder();
    for (int i = 0; i < intPart.length(); i++) {
      if (i > 0 && (intPart.length() - i) % 3 == 0 && Character.isDigit(intPart.charAt(i - 1))) {
        sb.append(NBSP);
      }
      sb.append(intPart.charAt(i));
    }
    return sb + frac;
  }

  /**
   * "52 000 Kč", "od 30 000 Kč", "24 900–30 000 Kč"; hourly wages end in "Kč/hod". Null when there
   * is no wage.
   */
  static String wage(BigDecimal from, BigDecimal to, String unit) {
    if (from == null && to == null) {
      return null;
    }
    String suffix = NBSP + ("hour".equals(unit) ? "Kč/hod" : "Kč");
    if (from != null && to != null && from.compareTo(to) != 0) {
      return number(from) + "–" + number(to) + suffix;
    }
    if (from != null && to != null) {
      return number(from) + suffix;
    }
    return from != null ? "od " + number(from) + suffix : "do " + number(to) + suffix;
  }

  /** Monthly figure of the larger value, hourly rates at {@link #HOURS_PER_MONTH}. */
  static BigDecimal monthlyMax(BigDecimal from, BigDecimal to, String unit) {
    BigDecimal max = from == null ? to : (to == null ? from : from.max(to));
    if (max == null) {
      return null;
    }
    return "hour".equals(unit)
        ? max.multiply(BigDecimal.valueOf(HOURS_PER_MONTH)).setScale(2, RoundingMode.HALF_UP)
        : max;
  }

  /** Lower case without accents, for the search box. */
  static String fold(String s) {
    return s == null
        ? ""
        : Normalizer.normalize(s, Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "")
            .toLowerCase(Locale.ROOT);
  }

  static String lowerFirst(String s) {
    return s.isEmpty() ? s : s.substring(0, 1).toLowerCase(Locale.ROOT) + s.substring(1);
  }

  static String join(String sep, List<String> parts) {
    return String.join(sep, parts.stream().filter(p -> p != null && !p.isBlank()).toList());
  }
}
