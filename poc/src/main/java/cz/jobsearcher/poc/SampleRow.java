package cz.jobsearcher.poc;

/** One company of the validation sample, with its (initially blank) ground truth. */
public record SampleRow(
    String ico,
    String resName,
    String aresName,
    String aresActive,
    String legalForm,
    boolean naturalPerson,
    String band,
    String address,
    String trueWebsite,
    String truthStatus,
    String truthEvidenceUrl,
    String truthNotes) {

  /** Name used for matching: the ARES name when present, else the RES name. */
  public String matchName() {
    return aresName != null && !aresName.isBlank() ? aresName : resName;
  }
}
