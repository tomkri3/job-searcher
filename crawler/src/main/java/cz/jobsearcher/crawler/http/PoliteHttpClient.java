package cz.jobsearcher.crawler.http;

/**
 * The only way an application talks to external sites: pacing, retries, robots.txt, redirects and
 * host policy are applied to every request.
 */
public interface PoliteHttpClient {

  /**
   * Opens a session for one run.
   *
   * @param source a label for logs only, e.g. {@code "company-sites"}
   * @param requestCap the most requests the session may send; the next one throws {@link
   *     RequestBudgetExceededException}
   */
  HttpSession openSession(String source, int requestCap);
}
