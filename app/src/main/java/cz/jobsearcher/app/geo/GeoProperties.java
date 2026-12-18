package cz.jobsearcher.app.geo;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The geocoder ({@code jobsearcher.geo.*}): fills {@code geo_point} from the public CUZK RUIAN
 * ArcGIS service. Runs only when the import is enabled (JOBSEARCHER_IMPORT_ENABLED).
 *
 * @param cron Spring cron (6 fields), evaluated in Europe/Prague; default 06:15
 * @param baseUrl the RUIAN MapServer, without a trailing slash
 * @param maxRequests most HTTP requests per run
 * @param minInterval pause between two requests
 * @param retryAfter a failed lookup is repeated after this
 * @param addressBatch address codes per request
 * @param municipalityBatch municipality codes per request (the polygons are large)
 * @param connectTimeout connect timeout
 * @param readTimeout timeout of one request
 */
@ConfigurationProperties("jobsearcher.geo")
public record GeoProperties(
    String cron,
    String baseUrl,
    int maxRequests,
    Duration minInterval,
    Duration retryAfter,
    int addressBatch,
    int municipalityBatch,
    Duration connectTimeout,
    Duration readTimeout) {

  public static final String DEFAULT_BASE_URL =
      "https://ags.cuzk.gov.cz/arcgis/rest/services/RUIAN/MapServer";

  public GeoProperties {
    cron = blank(cron) ? "0 15 6 * * *" : cron.strip();
    baseUrl = blank(baseUrl) ? DEFAULT_BASE_URL : baseUrl.strip().replaceAll("/+$", "");
    maxRequests = maxRequests <= 0 ? 50 : maxRequests;
    minInterval = minInterval == null ? Duration.ofSeconds(1) : minInterval;
    retryAfter = retryAfter == null ? Duration.ofDays(30) : retryAfter;
    addressBatch = addressBatch <= 0 ? 100 : addressBatch;
    municipalityBatch = municipalityBatch <= 0 ? 10 : municipalityBatch;
    connectTimeout = connectTimeout == null ? Duration.ofSeconds(15) : connectTimeout;
    readTimeout = readTimeout == null ? Duration.ofSeconds(60) : readTimeout;
  }

  private static boolean blank(String s) {
    return s == null || s.isBlank();
  }
}
