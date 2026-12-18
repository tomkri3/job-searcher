package cz.jobsearcher.boards;

import java.io.IOException;

/**
 * HTTP GET for a board reader. The implementation obeys robots.txt, paces requests per host and
 * enforces the run's request budget; readers never open network connections themselves.
 */
public interface BoardFetcher {

  /**
   * A fetched page.
   *
   * @param status the final HTTP status (after redirects)
   * @param body the response body, decoded as text; empty when there is none
   */
  record Page(int status, String body) {}

  /**
   * Fetches a URL.
   *
   * @throws BoardFetchException when robots.txt disallows the URL, the run's request budget is used
   *     up, or the host refuses us (403, 429, a challenge page); the reader stops and returns what
   *     it has
   */
  Page get(String url) throws IOException, InterruptedException, BoardFetchException;
}
