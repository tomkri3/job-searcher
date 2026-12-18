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

  /** employer_ico|title_norm|municipality_code, with "" for missing parts. */
  public String mergeKey() {
    String muni = jobMunicipalityCode();
    return (employerIco == null ? "" : employerIco)
        + "|"
        + titleNorm
        + "|"
        + (muni == null ? "" : muni);
  }
}
