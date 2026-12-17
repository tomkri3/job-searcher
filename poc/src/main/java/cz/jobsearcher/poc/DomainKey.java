package cz.jobsearcher.poc;

import cz.jobsearcher.websites.Domains;
import java.util.Locale;

/** Normalises URLs or hosts to a registrable domain for comparison. */
public final class DomainKey {
  private DomainKey() {}

  /** Registrable domain of a URL or bare host, ignoring scheme, {@code www.}, port and path. */
  public static String of(String urlOrHost) {
    if (urlOrHost == null || urlOrHost.isBlank()) {
      return null;
    }
    String s = urlOrHost.strip().toLowerCase(Locale.ROOT);
    if (!s.contains("://")) {
      s = "http://" + s;
    }
    String host = Domains.host(s);
    if (host == null) {
      return null;
    }
    if (host.endsWith(".")) {
      host = host.substring(0, host.length() - 1);
    }
    if (host.startsWith("www.")) {
      host = host.substring(4);
    }
    return Domains.registrable(host);
  }
}
