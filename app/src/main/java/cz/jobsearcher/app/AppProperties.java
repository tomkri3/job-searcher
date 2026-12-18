package cz.jobsearcher.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings ({@code application.yml}). The API token has no default: the app refuses to start
 * without a real one ({@link ApiTokenFilter}).
 */
@ConfigurationProperties("jobsearcher")
public record AppProperties(Api api, Upload upload) {

  public record Api(String token) {}

  /**
   * @param maxRequestBytes largest accepted request body (the zipped bundle)
   * @param maxEntries most files in a bundle
   * @param maxEntryBytes largest single file, uncompressed
   * @param maxTotalBytes largest bundle, uncompressed
   */
  public record Upload(
      long maxRequestBytes, int maxEntries, long maxEntryBytes, long maxTotalBytes) {}
}
