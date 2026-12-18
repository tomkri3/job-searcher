package cz.jobsearcher.boards;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What a reader gets for one run.
 *
 * @param fetcher the only way to the network
 * @param listingUrls listing pages to read, from the private config; each contains {@code {page}},
 *     the 1-based page number
 * @param maxListingPages the most pages to read per listing URL
 * @param maxDetails the most ad-detail pages to fetch in this run (new ads beyond it wait for the
 *     next run)
 * @param knownIds source ad ids of this board already stored (open or closed); their detail pages
 *     are not fetched again
 * @param localityInArea true when a locality text from a listing or ad (a town, possibly with a
 *     town part) lies in the search area
 */
public record BoardContext(
    BoardFetcher fetcher,
    List<String> listingUrls,
    int maxListingPages,
    int maxDetails,
    Set<String> knownIds,
    Predicate<String> localityInArea) {}
