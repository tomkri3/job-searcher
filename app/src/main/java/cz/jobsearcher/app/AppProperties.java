package cz.jobsearcher.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings ({@code application.yml}). The API token has no default: the app refuses to start
 * without a real one ({@link ApiTokenFilter}).
 */
@ConfigurationProperties("jobsearcher")
public record AppProperties(Api api, Upload upload, Ui ui) {

  public record Api(String token) {}

  /**
   * @param maxRequestBytes largest accepted request body (the zipped bundle)
   * @param maxEntries most files in a bundle
   * @param maxEntryBytes largest single file, uncompressed
   * @param maxTotalBytes largest bundle, uncompressed
   */
  public record Upload(
      long maxRequestBytes, int maxEntries, long maxEntryBytes, long maxTotalBytes) {}

  /**
   * The web UI. The password has no default: unset (or shorter than {@value Ui#MIN_PASSWORD}
   * characters) the UI answers 503 and the API keeps working.
   *
   * @param password the single login password
   * @param cookieSecure sets the Secure flag on the session and visit cookies (HTTPS only)
   * @param languageName the preferred language as shown in reason lines and table rows
   * @param languageGroupLabel heading of the group of offers that mention it
   * @param applyUrlTemplate portal URL of an ad; {id} is replaced by the source ad id
   */
  public record Ui(
      String password,
      boolean cookieSecure,
      String languageName,
      String languageGroupLabel,
      String applyUrlTemplate) {
    public static final int MIN_PASSWORD = 12;
    public static final String DEFAULT_APPLY_URL =
        "https://up.gov.cz/volna-mista-v-cr#/volna-mista-detail/{id}";

    public Ui {
      password = password == null ? "" : password;
      languageName = blank(languageName) ? "Preferovaný jazyk" : languageName.strip();
      languageGroupLabel =
          blank(languageGroupLabel) ? "Nabídky s preferovaným jazykem" : languageGroupLabel.strip();
      applyUrlTemplate = blank(applyUrlTemplate) ? DEFAULT_APPLY_URL : applyUrlTemplate.strip();
    }

    public boolean enabled() {
      return password.length() >= MIN_PASSWORD;
    }

    private static boolean blank(String s) {
      return s == null || s.isBlank();
    }
  }
}
