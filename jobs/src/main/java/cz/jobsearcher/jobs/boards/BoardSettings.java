package cz.jobsearcher.jobs.boards;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * The settings of one board, from the private properties file: {@code boards.enabled} (comma list
 * of source codes; empty or missing means none) and, per code, {@code boards.<code>.listingUrls}
 * (comma separated, each with {@code {page}}), {@code maxListingPages} (30), {@code maxDetails}
 * (300), {@code maxRequests} (400) and {@code minIntervalMs} (jenprace 1000, easyprace 1500,
 * dobraprace 5000, other 2000).
 */
public record BoardSettings(
    String code,
    List<String> listingUrls,
    int maxListingPages,
    int maxDetails,
    int maxRequests,
    Duration minInterval) {

  private static final Map<String, Long> DEFAULT_INTERVAL_MS =
      Map.of("jenprace", 1000L, "easyprace", 1500L, "dobraprace", 5000L);

  public BoardSettings {
    listingUrls = List.copyOf(listingUrls);
  }

  /** The enabled boards, in the order of {@code boards.enabled}. */
  public static List<BoardSettings> load(Path properties) {
    var props = new Properties();
    try (Reader r = Files.newBufferedReader(properties, StandardCharsets.UTF_8)) {
      props.load(r);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return parse(props);
  }

  static List<BoardSettings> parse(Properties props) {
    List<BoardSettings> out = new ArrayList<>();
    for (String code : split(props.getProperty("boards.enabled", ""))) {
      String p = "boards." + code + ".";
      out.add(
          new BoardSettings(
              code,
              split(props.getProperty(p + "listingUrls", "")),
              integer(props, p + "maxListingPages", 30),
              integer(props, p + "maxDetails", 300),
              integer(props, p + "maxRequests", 400),
              Duration.ofMillis(
                  integer(
                      props,
                      p + "minIntervalMs",
                      DEFAULT_INTERVAL_MS.getOrDefault(code, 2000L).intValue()))));
    }
    return out;
  }

  private static List<String> split(String s) {
    List<String> out = new ArrayList<>();
    for (String x : s.split(",")) {
      if (!x.isBlank()) {
        out.add(x.strip());
      }
    }
    return out;
  }

  private static int integer(Properties props, String key, int fallback) {
    String v = props.getProperty(key);
    if (v == null || v.isBlank()) {
      return fallback;
    }
    try {
      return Integer.parseInt(v.strip());
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("not a number: " + key + "=" + v, e);
    }
  }
}
