package cz.jobsearcher.app.ui;

import java.util.Map;

/**
 * The required education as an ordered level, from the stored MPSV code ({@code education_min}).
 * The order is the order of the filter choices: "the job requires at most this level".
 */
enum EducationLevel {
  ZAKLADNI("zakladni", "základní", "nejvýše základní"),
  VYUCENI("vyuceni", "vyučení", "nejvýše vyučení"),
  MATURITA("maturita", "maturita", "nejvýše maturita"),
  VOS("vos", "vyšší odborné", "nejvýše vyšší odborné"),
  VS("vs", "vysokoškolské", "nejvýše vysokoškolské");

  private static final Map<String, EducationLevel> BY_CODE =
      Map.ofEntries(
          Map.entry("bezVzdel", ZAKLADNI),
          Map.entry("neuplZakl", ZAKLADNI),
          Map.entry("zaklPraktSkol", ZAKLADNI),
          Map.entry("nizsiStred", ZAKLADNI),
          Map.entry("nizsiStredOdbor", VYUCENI),
          Map.entry("stredOdborVyuc", VYUCENI),
          Map.entry("stredOdbor", VYUCENI),
          Map.entry("usoSMatVyuc", MATURITA),
          Map.entry("usoSMat", MATURITA),
          Map.entry("usv", MATURITA),
          Map.entry("konz", VOS),
          Map.entry("vyssOdbor", VOS),
          Map.entry("bakal", VS),
          Map.entry("vysoka", VS),
          Map.entry("doktor", VS));

  private final String param;
  private final String label;
  private final String summary;

  EducationLevel(String param, String label, String summary) {
    this.param = param;
    this.label = label;
    this.summary = summary;
  }

  /** The value of the {@code vzdelani} parameter. */
  public String getParam() {
    return param;
  }

  /** The choice as shown in the radio list. */
  public String getLabel() {
    return label;
  }

  /** The text after "Vzdělání: ". */
  public String getSummary() {
    return summary;
  }

  /** The level of a stored code; null for no code or an unknown one. */
  static EducationLevel ofCode(String code) {
    return code == null ? null : BY_CODE.get(code);
  }

  /** The level of a request parameter; null (any) for no or an invalid value. */
  static EducationLevel ofParam(String value) {
    if (value == null) {
      return null;
    }
    for (EducationLevel l : values()) {
      if (l.param.equals(value.strip())) {
        return l;
      }
    }
    return null;
  }
}
