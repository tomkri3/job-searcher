package cz.jobsearcher.store;

/** A bundle that is refused: malformed, not allowed, or over a limit. */
public final class BundleException extends RuntimeException {
  /** Why the bundle was refused. */
  public enum Reason {
    /** Not a valid bundle: bad zip, unknown path, zip-slip, duplicate entry, empty. */
    INVALID,
    /** A limit (entry count, entry size, total size) was exceeded. */
    TOO_LARGE
  }

  private final Reason reason;

  public BundleException(Reason reason, String message) {
    super(message);
    this.reason = reason;
  }

  public BundleException(Reason reason, String message, Throwable cause) {
    super(message, cause);
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}
