package cz.jobsearcher.websites;

/**
 * HTML GET port. Implementations are expected to handle politeness (robots.txt, pacing, retries,
 * cooldowns) and must not throw for ordinary failures: return {@link FetchResult.Blocked} or {@link
 * FetchResult.Failed} instead.
 */
public interface PageFetcher {
  FetchResult fetch(String url);
}
