package cz.jobsearcher.websites;

public enum CandidateOutcome {
  DNS_FAIL,
  FETCH_FAILED,
  BLOCKED,
  PARKED,
  NO_ICO,
  CONFIRMED,
  /** Registry / directory / government site, or a domain unrelated to the company name. */
  NOT_COMPANY_SITE
}
