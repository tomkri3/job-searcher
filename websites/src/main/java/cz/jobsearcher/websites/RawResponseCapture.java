package cz.jobsearcher.websites;

/**
 * Hands the raw body of the last search response from a {@link SearchProvider} to the caller on the
 * same thread, without changing {@code SearchProvider.search(String)} and across wrapping providers
 * (budget guards etc.). The provider calls {@link #set}; the matcher calls {@link #clear} before
 * and {@link #take} after a live search. The body is never logged.
 */
public final class RawResponseCapture {
  private RawResponseCapture() {}

  private static final ThreadLocal<String> LAST = new ThreadLocal<>();

  public static void set(String rawJson) {
    LAST.set(rawJson);
  }

  public static void clear() {
    LAST.remove();
  }

  /** The captured body (may be null) and clears it. */
  public static String take() {
    String s = LAST.get();
    LAST.remove();
    return s;
  }
}
