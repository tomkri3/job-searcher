package cz.jobsearcher.companies;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Filter criteria for RES rows. Region is entirely caller configuration.
 *
 * @param districtCodes accepted OKRESLAU codes (e.g. CZ0100); empty = any district
 * @param municipalityCodes accepted ICZUJ codes; empty = any. Note: for statutory cities ICZUJ
 *     holds city-district codes, not the municipality code, so use {@code municipalityNames} to
 *     select a whole city
 * @param municipalityNames accepted OBEC_TEXT names, compared case-insensitively, ignoring
 *     diacritics and surrounding whitespace; empty = any
 * @param minEmployees include bands that can hold at least this many employees (see {@link
 *     EmployeeBand#reaches}); bands with "not stated" are excluded unless {@code includeNotStated}
 * @param includeNotStated also keep rows whose KATPO is empty or 000
 * @param activeOnly drop rows with a cessation date (DDATZAN)
 */
public record CompanyFilter(
    Set<String> districtCodes,
    Set<String> municipalityCodes,
    Set<String> municipalityNames,
    int minEmployees,
    boolean includeNotStated,
    boolean activeOnly) {

  public CompanyFilter {
    districtCodes = Set.copyOf(districtCodes);
    municipalityCodes = Set.copyOf(municipalityCodes);
    municipalityNames =
        municipalityNames.stream()
            .map(CompanyFilter::normalize)
            .collect(Collectors.toUnmodifiableSet());
  }

  public static CompanyFilter of(
      Set<String> districtCodes, Set<String> municipalityCodes, int minEmployees) {
    return new CompanyFilter(districtCodes, municipalityCodes, Set.of(), minEmployees, false, true);
  }

  /** Same filter restricted to the given municipality names. */
  public CompanyFilter withMunicipalityNames(Set<String> names) {
    return new CompanyFilter(
        districtCodes, municipalityCodes, names, minEmployees, includeNotStated, activeOnly);
  }

  boolean matchesBand(EmployeeBand band) {
    return band.isNotStated() ? includeNotStated : band.reaches(minEmployees);
  }

  boolean matchesMunicipalityName(String name) {
    return municipalityNames.isEmpty() || municipalityNames.contains(normalize(name));
  }

  static String normalize(String s) {
    return Normalizer.normalize(s.trim(), Normalizer.Form.NFD)
        .replaceAll("[\\p{M}]+", "")
        .toLowerCase(Locale.ROOT);
  }
}
