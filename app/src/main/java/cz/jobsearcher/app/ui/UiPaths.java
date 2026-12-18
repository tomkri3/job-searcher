package cz.jobsearcher.app.ui;

import java.util.Set;
import java.util.regex.Pattern;

/** Which request paths belong to the web UI (password login) rather than the API (bearer). */
public final class UiPaths {
  private UiPaths() {}

  public static final String LOGIN = "/prihlaseni";

  private static final Set<String> EXACT =
      Set.of(
          "/",
          "/ulozene",
          "/odpovezeno",
          "/skryte",
          "/mapa",
          "/mapa/data",
          "/admin",
          "/admin/import",
          "/admin/souradnice",
          LOGIN,
          "/odhlaseni");
  private static final Pattern JOB = Pattern.compile("/nabidka/[0-9]{1,18}(/(stav|poznamka))?");
  private static final String ASSETS = "/assets/";
  // The map libraries (Leaflet and its marker clusters), served from the WebJars on the classpath.
  private static final Pattern WEBJAR =
      Pattern.compile("/webjars/leaflet(\\.markercluster)?/[0-9.]+/dist/[A-Za-z0-9._/-]+");

  /** The path must already be the plain path of {@code ApiTokenFilter.plainPath}. */
  public static boolean isUi(String path) {
    return path != null
        && (EXACT.contains(path)
            || JOB.matcher(path).matches()
            || WEBJAR.matcher(path).matches()
            || (path.startsWith(ASSETS) && path.length() > ASSETS.length()));
  }

  /** Reachable without a session: the login page and static assets. */
  static boolean isPublic(String path) {
    return path.equals(LOGIN) || path.startsWith(ASSETS) || WEBJAR.matcher(path).matches();
  }
}
