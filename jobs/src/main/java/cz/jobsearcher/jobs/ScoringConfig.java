package cz.jobsearcher.jobs;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Word lists and CZ-ISCO prefixes of the rule scorer. They are private configuration (the repo is
 * public): keys {@code score.titlePositive}, {@code score.titleNegative}, {@code
 * score.juniorWords}, {@code score.officeCzIscoPrefixes} and {@code score.technicalCzIscoPrefixes}
 * and {@code score.manualCzIscoPrefixes} in {@code config/poc.properties}, comma-separated.
 */
public record ScoringConfig(
    List<String> titlePositive,
    List<String> titleNegative,
    List<String> juniorWords,
    List<String> officePrefixes,
    List<String> technicalPrefixes,
    List<String> manualPrefixes) {

  public ScoringConfig {
    titlePositive = List.copyOf(titlePositive);
    titleNegative = List.copyOf(titleNegative);
    juniorWords = List.copyOf(juniorWords);
    officePrefixes = List.copyOf(officePrefixes);
    technicalPrefixes = List.copyOf(technicalPrefixes);
    manualPrefixes = List.copyOf(manualPrefixes);
  }

  /** No words, no prefixes: nothing scores, only the language flag sets a tier. */
  public static ScoringConfig empty() {
    return new ScoringConfig(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
  }

  public static ScoringConfig load(Path properties) {
    var props = new Properties();
    try (Reader r = Files.newBufferedReader(properties, StandardCharsets.UTF_8)) {
      props.load(r);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return new ScoringConfig(
        list(props, "score.titlePositive"),
        list(props, "score.titleNegative"),
        list(props, "score.juniorWords"),
        list(props, "score.officeCzIscoPrefixes"),
        list(props, "score.technicalCzIscoPrefixes"),
        list(props, "score.manualCzIscoPrefixes"));
  }

  private static List<String> list(Properties props, String key) {
    List<String> out = new ArrayList<>();
    for (String s : props.getProperty(key, "").split(",")) {
      if (!s.isBlank()) {
        out.add(s.trim());
      }
    }
    return out;
  }
}
