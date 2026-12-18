package cz.jobsearcher.poc;

import cz.jobsearcher.websites.MatchResult;

/**
 * One matcher result plus run metadata.
 *
 * @param searchSkippedBudget the search step was wanted but refused because the query budget was
 *     used up (the result is then not a real "no result"); {@code result.searches()} already
 *     excludes that refused call
 * @param error unexpected exception message, null normally
 */
public record ResultRow(
    MatchResult result, long elapsedMs, boolean searchSkippedBudget, String error) {}
