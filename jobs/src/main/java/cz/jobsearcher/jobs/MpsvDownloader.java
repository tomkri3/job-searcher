package cz.jobsearcher.jobs;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Downloads the MPSV file with a conditional GET: {@code If-None-Match} with the last ETag and
 * {@code If-Modified-Since} with the last modification time. 304 means unchanged. The body is
 * streamed to a file, never held in memory, and capped. A 5xx or an I/O error (a failed connect, a
 * dropped body) is retried once after a delay; that is the second and last request of the run.
 * Redirects are not followed (a redirect would be a third request); it fails the run with the
 * Location in the message.
 */
public final class MpsvDownloader {
  private static final Logger LOG = LoggerFactory.getLogger(MpsvDownloader.class);

  public static final String DEFAULT_URL =
      "https://data.mpsv.cz/od/soubory/volna-mista/volna-mista.json";
  public static final String USER_AGENT = "job-searcher/1 (personal, non-commercial)";
  public static final long DEFAULT_MAX_BYTES = 1024L * 1024 * 1024;
  public static final int MAX_REQUESTS = 2;

  /** What the last successful run saw. Either part may be null. */
  public record Validators(String etag, Instant lastModified) {
    public static final Validators NONE = new Validators(null, null);
  }

  /**
   * @param file the downloaded file, null when {@code notModified}
   * @param requests HTTP requests sent (1 or 2)
   */
  public record Result(
      boolean notModified,
      Path file,
      String etag,
      Instant lastModified,
      long bytes,
      int requests) {}

  /** A failed download; carries the number of requests sent. */
  public static final class DownloadException extends IOException {
    private final int requests;

    DownloadException(String message, Throwable cause, int requests) {
      super(message, cause);
      this.requests = requests;
    }

    public int requests() {
      return requests;
    }
  }

  private final String url;
  private final Duration connectTimeout;
  private final Duration readTimeout;
  private final Duration retryDelay;
  private final long maxBytes;

  public MpsvDownloader(
      String url,
      Duration connectTimeout,
      Duration readTimeout,
      Duration retryDelay,
      long maxBytes) {
    this.url = url;
    this.connectTimeout = connectTimeout;
    this.readTimeout = readTimeout;
    this.retryDelay = retryDelay;
    this.maxBytes = maxBytes;
  }

  /** A failure that is not worth a second request (4xx, a redirect, over the size cap). */
  private static final class Fatal extends IOException {
    Fatal(String message) {
      super(message);
    }
  }

  /**
   * @param target where the body goes on a 200 (created or truncated); deleted again on a failure
   */
  public Result download(Validators previous, Path target)
      throws DownloadException, InterruptedException {
    IOException last = null;
    for (int attempt = 1; attempt <= MAX_REQUESTS; attempt++) {
      try {
        return request(previous, target, attempt);
      } catch (Fatal e) {
        deleteQuietly(target);
        throw new DownloadException(e.getMessage(), e, attempt);
      } catch (IOException e) {
        deleteQuietly(target);
        last = e;
        LOG.warn("MPSV request {} failed: {}", attempt, e.toString());
        if (attempt < MAX_REQUESTS) {
          Thread.sleep(retryDelay);
        }
      }
    }
    throw new DownloadException(
        "MPSV download failed after " + MAX_REQUESTS + " requests: " + last, last, MAX_REQUESTS);
  }

  private Result request(Validators previous, Path target, int attempt) throws IOException {
    HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
    try {
      conn.setInstanceFollowRedirects(false);
      conn.setConnectTimeout((int) connectTimeout.toMillis());
      conn.setReadTimeout((int) readTimeout.toMillis());
      conn.setRequestProperty("User-Agent", USER_AGENT);
      conn.setRequestProperty("Accept", "application/json");
      if (previous.etag() != null) {
        conn.setRequestProperty("If-None-Match", previous.etag());
      }
      if (previous.lastModified() != null) {
        conn.setRequestProperty(
            "If-Modified-Since",
            DateTimeFormatter.RFC_1123_DATE_TIME.format(
                previous.lastModified().atZone(ZoneOffset.UTC)));
      }
      int status = conn.getResponseCode();
      String etag = conn.getHeaderField("ETag");
      Instant modified = parseDate(conn.getHeaderField("Last-Modified"));
      if (status == 304) {
        return new Result(true, null, etag != null ? etag : previous.etag(), modified, 0, attempt);
      }
      if (status >= 500) {
        throw new IOException("MPSV answered HTTP " + status);
      }
      if (status != 200) {
        String where = conn.getHeaderField("Location");
        throw new Fatal(
            "MPSV answered HTTP " + status + (where != null ? " (Location: " + where + ")" : ""));
      }
      long declared = conn.getContentLengthLong();
      if (declared > maxBytes) {
        throw new Fatal("MPSV file is " + declared + " bytes, over the cap of " + maxBytes);
      }
      long written = 0;
      try (InputStream in = conn.getInputStream();
          OutputStream out = Files.newOutputStream(target)) {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
          written += n;
          if (written > maxBytes) {
            throw new Fatal("MPSV file is over the cap of " + maxBytes + " bytes");
          }
          out.write(buf, 0, n);
        }
      }
      if (declared >= 0 && written != declared) {
        throw new IOException("MPSV body ended after " + written + " of " + declared + " bytes");
      }
      return new Result(false, target, etag, modified, written, attempt);
    } finally {
      conn.disconnect();
    }
  }

  private static Instant parseDate(String header) {
    if (header == null) {
      return null;
    }
    try {
      return ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  private static void deleteQuietly(Path p) {
    try {
      Files.deleteIfExists(p);
    } catch (IOException e) {
      LOG.warn("cannot delete {}: {}", p, e.toString());
    }
  }
}
