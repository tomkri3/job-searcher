package cz.jobsearcher.sources;

import java.util.List;

/** A company id with its distinctive name tokens (normalised: lowercase ASCII letters/digits). */
public record CompanyTokens(String ico, List<String> tokens) {}
