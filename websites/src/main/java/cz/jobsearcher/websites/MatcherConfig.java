package cz.jobsearcher.websites;

import java.util.List;

/**
 * Tunables.
 *
 * @param maxGuesses cap on .cz (or name-embedded) domain-guess candidates
 * @param fallbackTlds extra TLDs tried for the top {@code fallbackLabelCount} labels after the .cz
 *     guesses (not counted in {@code maxGuesses}); empty disables the fallback
 * @param fallbackLabelCount how many of the top labels get the fallback TLDs
 * @param maxSubpages cap on sub-pages (linked or from the sitemap) fetched per candidate
 * @param maxSearchCandidates distinct non-aggregator domains from search results to verify
 * @param searchWithName whether the search query includes the (legal-form-free) name besides the
 *     IČO
 */
public record MatcherConfig(
    int maxGuesses,
    List<String> fallbackTlds,
    int fallbackLabelCount,
    int maxSubpages,
    int maxSearchCandidates,
    boolean searchWithName) {

  public MatcherConfig(
      int maxGuesses,
      List<String> fallbackTlds,
      int maxSubpages,
      int maxSearchCandidates,
      boolean searchWithName) {
    this(maxGuesses, fallbackTlds, 2, maxSubpages, maxSearchCandidates, searchWithName);
  }

  public static MatcherConfig defaults() {
    return new MatcherConfig(12, List.of("com", "eu", "net"), 2, 8, 3, true);
  }
}
