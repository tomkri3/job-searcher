package cz.jobsearcher.companies;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResDownloaderTest {

  @Test
  void downloadsSkipsWhenFreshAndUsesEtagWhenStale(@TempDir Path dir) throws Exception {
    var requests = new AtomicInteger();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/res.csv",
        ex -> {
          requests.incrementAndGet();
          if ("\"v1\"".equals(ex.getRequestHeaders().getFirst("If-None-Match"))) {
            ex.sendResponseHeaders(304, -1);
          } else {
            byte[] b = "ICO\n00000001\n".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("ETag", "\"v1\"");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
          }
          ex.close();
        });
    server.start();
    try {
      var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/res.csv");
      var target = dir.resolve("res/res_data.csv");
      var dl = new ResDownloader(url, Duration.ofHours(1));
      dl.download(target);
      assertThat(Files.readString(target)).startsWith("ICO");
      assertThat(requests).hasValue(1);

      dl.download(target);
      assertThat(requests).hasValue(1);

      Files.setLastModifiedTime(target, FileTime.from(Instant.now().minus(Duration.ofDays(2))));
      dl.download(target);
      assertThat(requests).hasValue(2);
      assertThat(Files.readString(target)).startsWith("ICO");
    } finally {
      server.stop(0);
    }
  }
}
