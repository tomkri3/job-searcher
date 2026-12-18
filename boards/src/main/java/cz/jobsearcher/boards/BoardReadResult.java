package cz.jobsearcher.boards;

import java.util.List;
import java.util.Set;

/**
 * The outcome of one reader run.
 *
 * @param ads new in-area ads whose detail page was fetched and parsed
 * @param seenIds ids of live in-area ads observed in this run, new and known
 * @param goneIds ids whose detail page answered 404 or 410
 * @param completeSweep true when seenIds covers every live in-area ad of the board, so ads missing
 *     from it may be closed
 * @param listingRequests listing, sitemap and other non-detail requests made
 * @param detailRequests ad-detail requests made
 * @param warnings problems worth logging (an ad without a title, a page that failed to parse)
 */
public record BoardReadResult(
    List<BoardAd> ads,
    Set<String> seenIds,
    Set<String> goneIds,
    boolean completeSweep,
    int listingRequests,
    int detailRequests,
    List<String> warnings) {}
