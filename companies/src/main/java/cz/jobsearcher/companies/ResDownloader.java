package cz.jobsearcher.companies;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Downloads the RES open-data CSV, streaming to disk, skipping if the local copy is fresh. */
public final class ResDownloader {

  public static final URI DEFAULT_URL =
      URI.create("https://opendata.czso.cz/data/od_org03/res_data.csv");
  public static final String USER_AGENT = "job-searcher-poc/0.1";

  private static final Logger LOG = LoggerFactory.getLogger(ResDownloader.class);

  private final URI url;
  private final Duration maxAge;
  private final HttpClient client =
      HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();

  public ResDownloader(URI url, Duration maxAge) {
    this.url = url;
    this.maxAge = maxAge;
  }

  public ResDownloader(Duration maxAge) {
    this(DEFAULT_URL, maxAge);
  }

  /**
   * Ensures {@code target} holds a current copy. If it exists and is younger than maxAge, nothing
   * happens. Otherwise a conditional GET (If-None-Match with the stored ETag) is sent; a 304 just
   * refreshes the timestamp.
   *
   * @return the target path
   */
  public Path download(Path target) throws IOException, InterruptedException {
    Files.createDirectories(target.toAbsolutePath().getParent());
    Path etagFile = target.resolveSibling(target.getFileName() + ".etag");
    if (Files.exists(target)) {
      Instant modified = Files.getLastModifiedTime(target).toInstant();
      if (Duration.between(modified, Instant.now()).compareTo(maxAge) < 0) {
        LOG.info("RES copy at {} is fresh, skipping download", target);
        return target;
      }
    }
    var req = HttpRequest.newBuilder(url).header("User-Agent", USER_AGENT).GET();
    if (Files.exists(target) && Files.exists(etagFile)) {
      req.header("If-None-Match", Files.readString(etagFile).trim());
    }
    HttpResponse<InputStream> resp =
        client.send(req.build(), HttpResponse.BodyHandlers.ofInputStream());
    try (InputStream body = resp.body()) {
      if (resp.statusCode() == 304) {
        Files.setLastModifiedTime(target, java.nio.file.attribute.FileTime.from(Instant.now()));
        return target;
      }
      if (resp.statusCode() != 200) {
        throw new IOException("RES download failed: HTTP " + resp.statusCode());
      }
      Path part = target.resolveSibling(target.getFileName() + ".part");
      Files.copy(body, part, StandardCopyOption.REPLACE_EXISTING);
      Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
    resp.headers()
        .firstValue("ETag")
        .ifPresent(e -> {
          try {
            Files.writeString(etagFile, e);
          } catch (IOException ex) {
            LOG.warn("Cannot store ETag", ex);
          }
        });
    return target;
  }
}
