package cz.jobsearcher.websites;

import java.net.InetAddress;

/** Cheap DNS existence check, done before any HTTP request to a guessed domain. */
public interface DnsChecker {
  boolean exists(String host);

  /** Resolves via the system resolver. */
  static DnsChecker system() {
    return host -> {
      try {
        InetAddress.getByName(host);
        return true;
      } catch (Exception e) {
        return false;
      }
    };
  }
}
