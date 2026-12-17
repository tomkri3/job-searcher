package cz.jobsearcher.websites;

import java.util.List;

/**
 * Final per-company result.
 *
 * @param website normalised origin (e.g. {@code https://www.example.cz}) or null
 * @param method method that produced {@code website}; NONE when NOT_FOUND
 * @param httpFetches page fetches issued through the PageFetcher
 * @param searches live (non-cached) search requests made
 * @param searchCacheHits searches answered from the on-disk cache
 * @param fallbackTldsTried whether non-.cz fallback TLDs were tried
 * @param matcherVersion {@link WebsiteMatcher#VERSION} that produced this result; older cached
 *     results are recomputed
 * @param evidenceType what confirmed the website (CONFIRMED only)
 * @param sourceName name of the candidate source when {@code method} is SOURCE
 */
public record MatchResult(
    String ico,
    String name,
    String website,
    MatchStatus status,
    MatchMethod method,
    String evidenceUrl,
    List<CandidateAttempt> candidates,
    int httpFetches,
    int searches,
    int searchCacheHits,
    boolean fallbackTldsTried,
    int matcherVersion,
    EvidenceType evidenceType,
    String sourceName) {

  /** Without evidence type / source name. */
  public MatchResult(
      String ico,
      String name,
      String website,
      MatchStatus status,
      MatchMethod method,
      String evidenceUrl,
      List<CandidateAttempt> candidates,
      int httpFetches,
      int searches,
      int searchCacheHits,
      boolean fallbackTldsTried,
      int matcherVersion) {
    this(
        ico,
        name,
        website,
        status,
        method,
        evidenceUrl,
        candidates,
        httpFetches,
        searches,
        searchCacheHits,
        fallbackTldsTried,
        matcherVersion,
        null,
        null);
  }

  /** Convenience constructor for results not produced by the matcher (version 0). */
  public MatchResult(
      String ico,
      String name,
      String website,
      MatchStatus status,
      MatchMethod method,
      String evidenceUrl,
      List<CandidateAttempt> candidates,
      int httpFetches,
      int searches,
      int searchCacheHits,
      boolean fallbackTldsTried) {
    this(
        ico,
        name,
        website,
        status,
        method,
        evidenceUrl,
        candidates,
        httpFetches,
        searches,
        searchCacheHits,
        fallbackTldsTried,
        0);
  }
}
