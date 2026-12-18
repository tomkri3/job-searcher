package cz.jobsearcher.poc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Hand-found ground truth for one company. */
public record Truth(String ico, Status status, String website, String evidenceUrl, String notes) {

  /** All truth sites: {@code website} may hold several, separated by "|". */
  public List<String> websites() {
    if (website == null) {
      return List.of();
    }
    return java.util.Arrays.stream(website.split("[|]"))
        .map(String::strip)
        .filter(s -> !s.isEmpty())
        .toList();
  }

  public enum Status {
    FOUND,
    NONE,
    UNSURE
  }

  /** Parses a truth_status cell; blank (not yet labelled) gives empty. */
  public static Optional<Status> parseStatus(String s, String website) {
    String v = s == null ? "" : s.strip().toLowerCase(Locale.ROOT);
    return switch (v) {
      case "found" -> Optional.of(Status.FOUND);
      case "none" -> Optional.of(Status.NONE);
      case "unsure" -> Optional.of(Status.UNSURE);
      case "" ->
          website != null && !website.isBlank() ? Optional.of(Status.FOUND) : Optional.empty();
      default -> Optional.empty();
    };
  }

  /**
   * Truth keyed by IČO, from sample.csv and (if it exists) the labelling file. A labelled entry in
   * sample.csv wins; the labelling file fills the companies still unlabelled there. Unlabelled
   * companies are absent from the map.
   */
  public static Map<String, Truth> load(Path sampleFile, Path labellingFile) {
    var out = new HashMap<String, Truth>();
    if (Files.isRegularFile(sampleFile)) {
      Csv.readRecords(sampleFile).forEach(m -> add(out, m));
    }
    Path dir = sampleFile.toAbsolutePath().getParent();
    if (dir != null && Files.isDirectory(dir)) {
      for (Path part : partFiles(dir)) {
        Csv.readRecords(part).forEach(m -> add(out, m));
      }
    }
    if (labellingFile != null && Files.isRegularFile(labellingFile)) {
      Csv.readRecords(labellingFile).forEach(m -> add(out, m));
    }
    return out;
  }

  /** All {@code truth-part*.csv} files in {@code dir}, sorted by name. */
  static List<Path> partFiles(Path dir) {
    try (var s = Files.list(dir)) {
      return s.filter(
              f -> {
                String n = f.getFileName().toString();
                return n.startsWith("truth-part") && n.endsWith(".csv");
              })
          .sorted()
          .toList();
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private static void add(Map<String, Truth> out, Map<String, String> m) {
    String ico = m.get("ico");
    if (ico == null || out.containsKey(ico)) {
      return;
    }
    String site = m.getOrDefault("true_website", "");
    parseStatus(m.get("truth_status"), site)
        .ifPresent(st ->
            out.put(
                ico,
                new Truth(
                    ico,
                    st,
                    site,
                    m.getOrDefault("truth_evidence_url", ""),
                    m.getOrDefault("truth_notes", ""))));
  }

  static List<String> statuses() {
    return List.of("found", "none", "unsure");
  }
}
