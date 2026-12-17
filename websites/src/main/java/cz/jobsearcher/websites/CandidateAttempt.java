package cz.jobsearcher.websites;

/**
 * One candidate domain that was tried.
 *
 * @param domain candidate as generated / found (registrable domain or host)
 * @param source how the candidate was produced
 * @param outcome what happened
 * @param finalUrl home-page URL after redirects (null if never fetched)
 * @param redirectedToDomain registrable domain after redirects when different from the candidate
 * @param evidenceUrl page where the evidence was found (CONFIRMED only)
 * @param detail free-text detail (error message, HTTP status, ...)
 * @param evidenceType what confirmed it (CONFIRMED only)
 * @param sourceName name of the {@link CandidateSource} (source SOURCE only)
 */
public record CandidateAttempt(
    String domain,
    MatchMethod source,
    CandidateOutcome outcome,
    String finalUrl,
    String redirectedToDomain,
    String evidenceUrl,
    String detail,
    EvidenceType evidenceType,
    String sourceName) {

  public CandidateAttempt(
      String domain,
      MatchMethod source,
      CandidateOutcome outcome,
      String finalUrl,
      String redirectedToDomain,
      String evidenceUrl,
      String detail) {
    this(domain, source, outcome, finalUrl, redirectedToDomain, evidenceUrl, detail, null, null);
  }
}
