package cz.jobsearcher.websites;

public enum MatchMethod {
  DOMAIN_GUESS,
  SEARCH,
  NONE,
  /** A {@link CandidateSource} supplied the domain. */
  SOURCE
}
