package cz.jobsearcher.websites;

/** Outcome of a single HTML GET, as seen by the matcher. */
public sealed interface FetchResult {

  /** A response was received (any HTTP status). {@code finalUrl} is the URL after redirects. */
  record Page(int status, String finalUrl, String contentType, String body)
      implements FetchResult {}

  /** The fetch was refused (robots.txt disallow, host cooldown after 403/429, ...). */
  record Blocked(String reason) implements FetchResult {}

  /** The fetch failed (DNS, connect, TLS, timeout, retries exhausted, ...). */
  record Failed(String reason) implements FetchResult {}
}
