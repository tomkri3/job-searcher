package cz.jobsearcher.crawler.http;

import java.net.URI;

/**
 * The host policy forbids the URI's host for this session (not in the allowlist, or not an http(s)
 * URL with a host). Thrown before any I/O.
 */
public class HostNotAllowedException extends RuntimeException {

  private final String host;
  private final URI uri;

  public HostNotAllowedException(String host, URI uri) {
    super("host not allowed: " + host + " (" + uri + ")");
    this.host = host;
    this.uri = uri;
  }

  public String host() {
    return host;
  }

  public URI uri() {
    return uri;
  }
}
