package cz.jobsearcher.store;

import java.util.List;
import java.util.Map;

/**
 * Result of {@link DataExporter#verify}.
 *
 * @param fileCounts expected rows per table, from the files on disk
 * @param dbCounts actual rows per table
 * @param mismatches human-readable problems; empty when everything matches
 */
public record VerifyReport(
    Map<String, Long> fileCounts, Map<String, Long> dbCounts, List<String> mismatches) {
  public boolean ok() {
    return mismatches.isEmpty();
  }
}
