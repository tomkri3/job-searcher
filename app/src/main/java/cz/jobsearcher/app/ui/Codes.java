package cz.jobsearcher.app.ui;

import java.util.List;
import java.util.Map;

/**
 * Czech words for the MPSV code lists as stored in {@code job_ad} (the part after the slash of the
 * code id): education ({@code minPozadovaneVzdelani}), contract type ({@code pracovnePravniVztahy})
 * and shift ({@code smennost}).
 */
final class Codes {
  private Codes() {}

  private static final Map<String, String> EDUCATION =
      Map.ofEntries(
          Map.entry("bezVzdel", "bez vzdělání"),
          Map.entry("neuplZakl", "neukončené základní"),
          Map.entry("zaklPraktSkol", "základní"),
          Map.entry("nizsiStred", "nižší střední"),
          Map.entry("nizsiStredOdbor", "nižší střední odborné"),
          Map.entry("stredOdborVyuc", "střední odborné (vyučen)"),
          Map.entry("stredOdbor", "střední odborné"),
          Map.entry("usoSMatVyuc", "střední odborné s výučním listem a maturitou"),
          Map.entry("usoSMat", "střední odborné s maturitou"),
          Map.entry("usv", "střední všeobecné s maturitou"),
          Map.entry("konz", "konzervatoř"),
          Map.entry("vyssOdbor", "vyšší odborné"),
          Map.entry("bakal", "vysokoškolské (bakalář)"),
          Map.entry("vysoka", "vysokoškolské (magistr)"),
          Map.entry("doktor", "vysokoškolské (doktorát)"));

  private static final Map<String, String> CONTRACT =
      Map.of(
          "plny", "plný úvazek",
          "zkraceny", "zkrácený úvazek",
          "dpp", "DPP",
          "dpc", "DPČ",
          "sluzebni", "služební poměr");

  private static final Map<String, String> SHIFT =
      Map.ofEntries(
          Map.entry("jednoSm", "jedna směna"),
          Map.entry("dvouSm", "dvě směny"),
          Map.entry("triSm", "tři směny"),
          Map.entry("ctyrSm", "čtyři směny"),
          Map.entry("pruznaPd", "pružná pracovní doba"),
          Map.entry("nepretrzity", "nepřetržitý provoz"),
          Map.entry("deleneSm", "dělená směna"),
          Map.entry("turnus", "turnusy"),
          Map.entry("nocni", "noční směna"));

  /** Null for no code; an unknown code is shown as it is. */
  static String education(String code) {
    return code == null ? null : EDUCATION.getOrDefault(code, code);
  }

  /** True when the minimum education is basic school or none. */
  static boolean basicEducation(String code) {
    return "zaklPraktSkol".equals(code) || "bezVzdel".equals(code) || "neuplZakl".equals(code);
  }

  static String contracts(List<String> codes) {
    if (codes == null || codes.isEmpty()) {
      return null;
    }
    return String.join(", ", codes.stream().map(c -> CONTRACT.getOrDefault(c, c)).toList());
  }

  /** Null for no code or "undetermined". */
  static String shift(String code) {
    return code == null || code.equals("neurceno") ? null : SHIFT.getOrDefault(code, code);
  }
}
