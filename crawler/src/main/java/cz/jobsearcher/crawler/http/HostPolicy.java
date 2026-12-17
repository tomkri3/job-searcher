package cz.jobsearcher.crawler.http;

import java.net.URI;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which hosts a session may contact. Checked by {@link DefaultPoliteHttpClient} before any I/O
 * (also before the robots.txt fetch) for the request URI and for every redirect hop; a violation
 * throws {@link HostNotAllowedException}.
 *
 * <p>Only {@code http} and {@code https} URIs with a host are ever allowed. Beyond that there are
 * two modes: {@link #open()} allows every host (for crawling sites that are not known in advance),
 * {@link #allowlist(Collection)} allows only the listed host names (compared case-insensitively,
 * exact match, no wildcard).
 */
public final class HostPolicy {

  private static final HostPolicy OPEN = new HostPolicy(null);

  /** Null = open policy. */
  private final Set<String> allowedHosts;

  private HostPolicy(Set<String> allowedHosts) {
    this.allowedHosts = allowedHosts;
  }

  /** Every http(s) host is allowed. robots.txt, pacing and cooldowns still apply. */
  public static HostPolicy open() {
    return OPEN;
  }

  /**
   * Only the given hosts are allowed.
   *
   * @param hosts host names; blank entries are ignored. An empty collection allows no host at all.
   */
  public static HostPolicy allowlist(Collection<String> hosts) {
    return new HostPolicy(
        hosts.stream()
            .filter(h -> h != null && !h.isBlank())
            .map(h -> h.strip().toLowerCase(Locale.ROOT))
            .collect(Collectors.toUnmodifiableSet()));
  }

  /** True if this policy allows every host. */
  public boolean isOpen() {
    return allowedHosts == null;
  }

  /**
   * Throws {@link HostNotAllowedException} unless a session labelled {@code source} may contact
   * {@code uri}'s host. Never does I/O.
   */
  public void check(String source, URI uri) {
    String host =
        uri == null || uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    String scheme =
        uri == null || uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    if (host.isEmpty() || !(scheme.equals("http") || scheme.equals("https"))) {
      throw new HostNotAllowedException(host, uri);
    }
    if (allowedHosts != null && !allowedHosts.contains(host)) {
      throw new HostNotAllowedException(host, uri);
    }
  }
}
