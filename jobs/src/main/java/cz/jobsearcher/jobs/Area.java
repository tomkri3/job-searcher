package cz.jobsearcher.jobs;

import cz.jobsearcher.companies.Company;
import cz.jobsearcher.companies.CompanyListFile;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import javax.sql.DataSource;

/**
 * The target area as a set of municipality codes. The area is private configuration (the repo is
 * public): town names come from {@code filter.municipalityNames}, extra codes from {@code
 * area.municipalityCodes}. Display names of those extra codes come from {@code
 * area.municipalityCodeNames} ({@code code:Name,code:Name}).
 *
 * @param municipalityCodes 6-digit municipality codes counted as "in area"
 * @param municipalityNames display names by code (may lack some codes)
 */
public record Area(Set<String> municipalityCodes, Map<String, String> municipalityNames) {

  public Area {
    municipalityCodes = Set.copyOf(municipalityCodes);
    municipalityNames = Map.copyOf(municipalityNames);
  }

  public Area(Set<String> municipalityCodes) {
    this(municipalityCodes, Map.of());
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
    var props = read(properties);
    Set<String> codes = new HashSet<>();
    Map<String, String> display = new HashMap<>();
    configured(props, codes, display);
    Set<String> names = new HashSet<>();
    for (String n : props.getProperty("filter.municipalityNames", "").split(",")) {
      if (!n.isBlank()) {
        names.add(fold(n));
      }
    }
    if (!names.isEmpty() && Files.isRegularFile(companiesJsonl)) {
      Map<String, Set<String>> byName = new HashMap<>();
      Map<String, String> shown = new HashMap<>();
      for (Company c : CompanyListFile.read(companiesJsonl)) {
        if (c.municipalityName() != null
            && c.municipalityCode() != null
            && names.contains(fold(c.municipalityName()))) {
          byName
              .computeIfAbsent(fold(c.municipalityName()), k -> new HashSet<>())
              .add(c.municipalityCode());
          shown.putIfAbsent(fold(c.municipalityName()), c.municipalityName().trim());
        }
      }
      byName.forEach((name, set) -> {
        if (set.size() == 1) {
          String code = set.iterator().next();
          codes.add(code);
          display.putIfAbsent(code, shown.get(name));
        }
      });
    }
    return new Area(codes, display);
  }

  /**
   * The area of the server: the municipality codes and names of the area list in the database
   * ({@code company} rows with {@code origin = 'area_list'}), plus the configured {@code
   * area.municipalityCodes} and {@code area.municipalityCodeNames}. The same rule as {@link #load}:
   * a town name that carries several distinct codes in the list (a statutory city, whose RES codes
   * are city-district codes) contributes none of them, its configured code does. Names from the
   * configuration win over names from the list.
   */
  public static Area fromDatabase(DataSource ds, Path properties) throws SQLException {
    var props = read(properties);
    Set<String> codes = new HashSet<>();
    Map<String, String> display = new HashMap<>();
    configured(props, codes, display);
    Map<String, Set<String>> byName = new HashMap<>();
    Map<String, String> shown = new HashMap<>();
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "select distinct municipality_code, municipality_name from company"
                    + " where origin = 'area_list' and municipality_code is not null")) {
      while (rs.next()) {
        String code = rs.getString(1).trim();
        String name = rs.getString(2);
        if (name == null || name.isBlank()) {
          codes.add(code);
        } else {
          byName.computeIfAbsent(fold(name), k -> new HashSet<>()).add(code);
          shown.putIfAbsent(fold(name), name.trim());
        }
      }
    }
    byName.forEach((name, set) -> {
      if (set.size() == 1) {
        String code = set.iterator().next();
        codes.add(code);
        display.putIfAbsent(code, shown.get(name));
      }
    });
    return new Area(codes, display);
  }

  private static Properties read(Path properties) {
    var props = new Properties();
    try (Reader r = Files.newBufferedReader(properties, StandardCharsets.UTF_8)) {
      props.load(r);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return props;
  }

  private static void configured(Properties props, Set<String> codes, Map<String, String> display) {
    for (String pair : props.getProperty("area.municipalityCodeNames", "").split(",")) {
      int i = pair.indexOf(':');
      if (i > 0 && !pair.substring(i + 1).isBlank()) {
        display.put(pair.substring(0, i).trim(), pair.substring(i + 1).trim());
      }
    }
    for (String c : props.getProperty("area.municipalityCodes", "").split(",")) {
      if (!c.isBlank()) {
        codes.add(c.trim());
      }
    }
  }

  private static String fold(String s) {
    return Normalizer.normalize(s.trim(), Normalizer.Form.NFD)
        .replaceAll("\\p{M}+", "")
        .toLowerCase(Locale.ROOT);
  }
}
