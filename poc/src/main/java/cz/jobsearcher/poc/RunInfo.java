package cz.jobsearcher.poc;

/** Run-level facts the report needs. */
public record RunInfo(
    long wallMillis,
    boolean searchEnabled,
    int searchBudget,
    int liveQueriesUsed,
    int companies,
    int searchSkippedCompanies) {}
