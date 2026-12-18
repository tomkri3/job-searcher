package cz.jobsearcher.app.imports;

import cz.jobsearcher.jobs.AresEmployerResolver;
import cz.jobsearcher.jobs.MpsvDownloader;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The nightly MPSV import ({@code jobsearcher.import.*}, {@code application.yml}). Off unless
 * {@code enabled}; nothing is downloaded otherwise, scheduled or manual.
 *
 * @param enabled JOBSEARCHER_IMPORT_ENABLED
 * @param cron Spring cron (6 fields), evaluated in Europe/Prague; "-" disables the schedule
 * @param privateConfig path of the private properties file (JOBSEARCHER_PRIVATE_CONFIG); blank: the
 *     import refuses to run
 * @param mpsvUrl the MPSV open-data file
 * @param maxBytes size cap of the download
 * @param connectTimeout connect timeout of the download
 * @param readTimeout read timeout of the download (per read, not for the whole body)
 * @param retryDelay pause before the one retry after a 5xx or an I/O error
 * @param tempDir where the download goes; blank: the system temp directory
 * @param aresBaseUrl ARES detail endpoint
 * @param aresMaxLookups most ARES lookups per run
 * @param aresMinInterval pause between two ARES requests (ARES asks for no parallel clients)
 * @param aresNotFoundRecheck a cached "not found" is looked up again after this
 */
@ConfigurationProperties("jobsearcher.import")
public record ImportProperties(
    boolean enabled,
    String cron,
    String privateConfig,
    String mpsvUrl,
    long maxBytes,
    Duration connectTimeout,
    Duration readTimeout,
    Duration retryDelay,
    String tempDir,
    String aresBaseUrl,
    int aresMaxLookups,
    Duration aresMinInterval,
    Duration aresNotFoundRecheck) {

  public ImportProperties {
    cron = blank(cron) ? "0 30 4 * * *" : cron.strip();
    mpsvUrl = blank(mpsvUrl) ? MpsvDownloader.DEFAULT_URL : mpsvUrl.strip();
    maxBytes = maxBytes <= 0 ? MpsvDownloader.DEFAULT_MAX_BYTES : maxBytes;
    connectTimeout = connectTimeout == null ? Duration.ofSeconds(30) : connectTimeout;
    readTimeout = readTimeout == null ? Duration.ofMinutes(2) : readTimeout;
    retryDelay = retryDelay == null ? Duration.ofMinutes(2) : retryDelay;
    aresBaseUrl =
        blank(aresBaseUrl)
            ? cz.jobsearcher.companies.AresClient.DEFAULT_BASE_URL
            : aresBaseUrl.strip();
    aresMaxLookups =
        aresMaxLookups <= 0 ? AresEmployerResolver.DEFAULT_MAX_LOOKUPS : aresMaxLookups;
    aresMinInterval = aresMinInterval == null ? Duration.ofSeconds(1) : aresMinInterval;
    aresNotFoundRecheck =
        aresNotFoundRecheck == null ? AresEmployerResolver.DEFAULT_RECHECK : aresNotFoundRecheck;
  }

  /** The private properties file, or null when none is configured. */
  public Path privateConfigPath() {
    return blank(privateConfig) ? null : Path.of(privateConfig.strip());
  }

  public Path tempDirPath() {
    return blank(tempDir) ? null : Path.of(tempDir.strip());
  }

  private static boolean blank(String s) {
    return s == null || s.isBlank();
  }
}
