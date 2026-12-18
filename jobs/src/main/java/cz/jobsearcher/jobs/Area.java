package cz.jobsearcher.jobs;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.CompanyListFile;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * The target area as a set of municipality codes. The area is private configuration (the repo is
 * public): town names come from {@code filter.municipalityNames}, extra codes from {@code
 * area.municipalityCodes}.
 *
 * @param municipalityCodes 6-digit municipality codes counted as "in area"
 */
public record Area(Set<String> municipalityCodes) {

  public Area {
    municipalityCodes = Set.copyOf(municipalityCodes);
  }

  public boolean contains(String municipalityCode) {
    return municipalityCode != null && municipalityCodes.contains(municipalityCode);
  }

  /**
   * Reads the configured codes and adds, for every configured town name that has exactly one
   * distinct municipality code in the company list, that code. Names with several codes (statutory
   * cities, whose RES codes are city-district codes) are ignored: they must be listed in {@code
   * area.municipalityCodes}.
   */
  public static Area load(Path properties, Path companiesJsonl) {
    var props = new Properties();
    try (Reader r = Files.newBufferedReader(properties, StandardCharsets.UTF_8)) {
      props.load(r);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    Set<String> codes = new HashSet<>();
    for (String c : props.getProperty("area.municipalityCodes", "").split(",")) {
      if (!c.isBlank()) {
        codes.add(c.trim());
      }
    }
    Set<String> names = new HashSet<>();
    for (String n : props.getProperty("filter.municipalityNames", "").split(",")) {
      if (!n.isBlank()) {
        names.add(fold(n));
      }
    }
    if (!names.isEmpty() && Files.isRegularFile(companiesJsonl)) {
      Map<String, Set<String>> byName = new HashMap<>();
      for (Company c : CompanyListFile.read(companiesJsonl)) {
        if (c.municipalityName() != null
            && c.municipalityCode() != null
            && names.contains(fold(c.municipalityName()))) {
          byName
              .computeIfAbsent(fold(c.municipalityName()), k -> new HashSet<>())
              .add(c.municipalityCode());
        }
      }
      byName.values().stream().filter(s -> s.size() == 1).forEach(codes::addAll);
    }
    return new Area(codes);
  }

  private static String fold(String s) {
    return Normalizer.normalize(s.trim(), Normalizer.Form.NFD)
        .replaceAll("\\p{M}+", "")
        .toLowerCase(Locale.ROOT);
  }
}
