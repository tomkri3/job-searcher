package cz.jobsearcher.jobs;

import java.util.List;
import java.util.regex.Pattern;

/**
 * The rule scorer (version {@value #VERSION}). Words match as whole words, ignoring case but not
 * accents (a word is delimited by anything that is not a letter or digit); a multi-word entry
 * matches as a phrase.
 */
public final class RuleScorer {
  public static final int VERSION = 2;

  private final List<Pattern> positive;
  private final List<Pattern> negative;
  private final List<Pattern> junior;
  private final ScoringConfig config;

  /**
   * @param ruleScore +1 per positive title word present, -1 per negative one
   * @param officeRole rule score above zero, or zero and an office CZ-ISCO prefix
   * @param technical the CZ-ISCO code has a technical prefix
   * @param manual the CZ-ISCO code has a manual-work prefix
   * @param junior a junior word in the title or description
   */
  public record Result(
      int ruleScore, boolean officeRole, boolean technical, boolean manual, boolean junior) {

    /**
     * 1 if the language is mentioned, else 3 for a non-technical, non-manual office role, else 9.
     */
    public int tier(boolean mentionsLanguage) {
      if (mentionsLanguage) {
        return 1;
      }
      return officeRole && !technical && !manual ? 3 : 9;
    }
  }

  public RuleScorer(ScoringConfig config) {
    this.config = config;
    this.positive = config.titlePositive().stream().map(RuleScorer::wholeWord).toList();
    this.negative = config.titleNegative().stream().map(RuleScorer::wholeWord).toList();
    this.junior = config.juniorWords().stream().map(RuleScorer::wholeWord).toList();
  }

  static Pattern wholeWord(String word) {
    return Pattern.compile(
        "(?<![\\p{L}\\p{N}])" + Pattern.quote(word.strip()) + "(?![\\p{L}\\p{N}])",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
  }

  public Result score(String title, String description, String czIsco) {
    String t = title == null ? "" : title;
    int score = 0;
    for (Pattern p : positive) {
      if (p.matcher(t).find()) {
        score++;
      }
    }
    for (Pattern p : negative) {
      if (p.matcher(t).find()) {
        score--;
      }
    }
    boolean office = score > 0 || (score == 0 && hasPrefix(czIsco, config.officePrefixes()));
    boolean technical = hasPrefix(czIsco, config.technicalPrefixes());
    boolean manual = hasPrefix(czIsco, config.manualPrefixes());
    String both = t + "\n" + (description == null ? "" : description);
    boolean isJunior = junior.stream().anyMatch(p -> p.matcher(both).find());
    return new Result(score, office, technical, manual, isJunior);
  }

  private static boolean hasPrefix(String code, List<String> prefixes) {
    return code != null && prefixes.stream().anyMatch(code::startsWith);
  }
}
