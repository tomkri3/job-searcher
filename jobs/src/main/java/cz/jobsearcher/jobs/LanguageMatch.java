package cz.jobsearcher.jobs;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The preferred-language rule, entirely from private configuration ({@code score.languagePattern},
 * {@code score.languageCodes}). With both unset the rule is off and nothing matches.
 *
 * @param pattern regex matched case-insensitively against the lower-cased title and description;
 *     null when not configured
 * @param codes MPSV language codes (the part after {@code Jazyk/}), matched against the ad's
 *     languages json
 */
public record LanguageMatch(Pattern pattern, Set<String> codes) {
  private static final Logger LOG = LoggerFactory.getLogger(LanguageMatch.class);

  public LanguageMatch {
    codes = Set.copyOf(codes);
  }

  /** The disabled rule. */
  public static LanguageMatch off() {
    return new LanguageMatch(null, Set.of());
  }

  /** Builds the rule from the two config values; both blank gives a disabled rule. */
  public static LanguageMatch of(String pattern, String codes) {
    Pattern p =
        pattern == null || pattern.isBlank()
            ? null
            : Pattern.compile(pattern.trim(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    Set<String> c =
        codes == null
            ? Set.of()
            : Stream.of(codes.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    return new LanguageMatch(p, c);
  }

  /** Reads {@code score.languagePattern} and {@code score.languageCodes}; warns once if off. */
  public static LanguageMatch load(Path properties) {
    var props = new Properties();
    try (Reader r = Files.newBufferedReader(properties, StandardCharsets.UTF_8)) {
      props.load(r);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    var m =
        of(props.getProperty("score.languagePattern"), props.getProperty("score.languageCodes"));
    if (!m.enabled()) {
      LOG.warn(
          "score.languagePattern and score.languageCodes are both empty: preferred-language"
              + " detection is off");
    }
    return m;
  }

  public boolean enabled() {
    return pattern != null || !codes.isEmpty();
  }

  /** True when the title or description matches the pattern, or the languages json has a code. */
  public boolean matches(String title, String description, String languagesJson) {
    if (pattern != null) {
      String text = (title == null ? "" : title) + "\n" + (description == null ? "" : description);
      if (pattern.matcher(text.toLowerCase(Locale.ROOT)).find()) {
        return true;
      }
    }
    if (!codes.isEmpty() && languagesJson != null) {
      String json = languagesJson.toLowerCase(Locale.ROOT);
      for (String code : codes) {
        if (json.contains("jazyk/" + code.toLowerCase(Locale.ROOT) + "\"")) {
          return true;
        }
      }
    }
    return false;
  }
}
