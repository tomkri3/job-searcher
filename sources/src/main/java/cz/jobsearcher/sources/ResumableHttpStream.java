package cz.jobsearcher.sources;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** HTTP GET stream that reopens with a Range request after an I/O failure and counts bytes. */
public final class ResumableHttpStream extends InputStream {

  private final HttpClient client =
      HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
  private final URI uri;
  private final int maxRetries;
  private InputStream current;
  private long position;

  public ResumableHttpStream(URI uri, int maxRetries) {
    this.uri = uri;
    this.maxRetries = maxRetries;
  }

  /** Bytes received from the network so far (also the next Range offset). */
  public long bytesTransferred() {
    return position;
  }

  private void open() throws IOException {
    try {
      HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60));
      if (position > 0) {
        b.header("Range", "bytes=" + position + "-");
      }
      HttpResponse<InputStream> r =
          client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
      int expected = position > 0 ? 206 : 200;
      if (r.statusCode() != expected) {
        r.body().close();
        throw new IOException("HTTP " + r.statusCode() + " for " + uri);
      }
      current = r.body();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException(e);
    }
  }

  @Override
  public int read(byte[] buf, int off, int len) throws IOException {
    IOException last = null;
    for (int attempt = 0; attempt <= maxRetries; attempt++) {
      try {
        if (current == null) {
          open();
        }
        int n = current.read(buf, off, len);
        if (n > 0) {
          position += n;
        }
        return n;
      } catch (IOException e) {
        last = e;
        closeQuietly();
        try {
          Thread.sleep(2000L * (attempt + 1));
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          throw e;
        }
      }
    }
    throw last;
  }

  @Override
  public int read() throws IOException {
    byte[] one = new byte[1];
    int n = read(one, 0, 1);
    return n < 0 ? -1 : one[0] & 0xff;
  }

  private void closeQuietly() {
    try {
      if (current != null) {
        current.close();
      }
    } catch (IOException ignored) {
      // best effort
    }
    current = null;
  }

  @Override
  public void close() {
    closeQuietly();
  }
}
