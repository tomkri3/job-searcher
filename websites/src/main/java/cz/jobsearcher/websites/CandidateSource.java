package cz.jobsearcher.websites;

import java.util.List;

/**
 * Port for external lookups that propose candidate websites (registry fields, open data, ...).
 * Candidates may be bare domains, hosts or URLs; they go through the same verification and
 * name-resemblance rules as search hits. Implementations should be cheap and must not throw for
 * "nothing known" (return an empty list).
 */
public interface CandidateSource {
  String name();

  List<String> candidates(CompanyRef company);
}
