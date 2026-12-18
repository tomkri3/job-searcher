package cz.jobsearcher.jobs;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** One MPSV ad mapped to the {@code job_ad} model (contacts already removed). */
public record JobAdRow(
    String sourceAdId,
    String url,
    String title,
    String titleNorm,
    String employerIco,
    String employerName,
    String czIsco,
    Integer placesCount,
    BigDecimal wageFrom,
    BigDecimal wageTo,
    String wageUnit,
    BigDecimal hoursPerWeek,
    String shift,
    String educationMin,
    List<String> employmentTypes,
    String languagesJson,
    String description,
    LocalDate postedAt,
    Instant changedAt,
    LocalDate validUntil,
    LocalDate startDate,
    String locationKind,
    List<Location> locations,
    String contentHash,
    String rawJson,
    boolean mentionsLanguage) {

  /** One workplace of an ad. */
  public record Location(
      String municipalityCode,
      String districtCode,
      String regionCode,
      String ruianAddressCode,
      String addressText,
      String postalCode,
      boolean inArea) {}

  /** First municipality among the workplaces: the job's municipality. */
  public String jobMunicipalityCode() {
    return locations.stream()
        .map(Location::municipalityCode)
        .filter(m -> m != null)
        .findFirst()
        .orElse(null);
  }

  /**
   * The key that merges the ads of one position. With an IČO: {@code ico|title_norm|municipality}.
   * Without one: {@code n:<normalised employer name>|title_norm|municipality}, so that different
   * employers' jobs with the same title stay apart; with no employer name either, the ad id keeps
   * the key unique to the ad. "" stands for a missing municipality.
   */
  public String mergeKey() {
    String muni = jobMunicipalityCode() == null ? "" : jobMunicipalityCode();
    if (employerIco != null) {
      return employerIco + "|" + titleNorm + "|" + muni;
    }
    String name = EmployerNames.normalise(employerName);
    if (name.isEmpty()) {
      return "x:" + sourceAdId + "|" + titleNorm + "|" + muni;
    }
    return "n:" + name + "|" + titleNorm + "|" + muni;
  }
}
