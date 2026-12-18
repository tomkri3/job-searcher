package cz.jobsearcher.jobs;

import java.sql.SQLException;
import java.util.Map;

/**
 * Makes sure the employers that the ads of a load name exist in {@code company}, before the ads are
 * written (the foreign keys of {@code job} and {@code job_ad} need them). An employer that cannot
 * be resolved is simply left out; the ad is then rejected by the foreign key, unless the resolver
 * inserts a placeholder row for it.
 */
public interface EmployerResolver {

  /**
   * @param unknown IČO to the employer name given by an ad, for every IČO that the ads about to be
   *     loaded name and that has no {@code company} row yet
   * @param stats receives the resolver's counters
   */
  void resolve(Map<String, String> unknown, LoadStats stats)
      throws SQLException, InterruptedException;
}
