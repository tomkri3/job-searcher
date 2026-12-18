package cz.jobsearcher.websites;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RawSearchCacheTest {
  private static final String BODY =
      "{\"web\":{\"results\":[{\"url\":\"https://a.cz/\",\"title\":\"A\","
          + "\"description\":\"Popis firmy A\",\"extra_snippets\":[\"x\"]}]},\"query\":{\"original\":\"q\"}}";

  @TempDir Path dir;

  private static Path onlySearchFile(Path dir) throws Exception {
    try (Stream<Path> s = Files.walk(dir.resolve("search"))) {
      return s.filter(Files::isRegularFile).findFirst().orElseThrow();
    }
  }

  @Test
  void braveBodyReachesTheCacheFileAsEmbeddedJson() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        ex -> {
          byte[] b = BODY.getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, b.length);
          ex.getResponseBody().write(b);
          ex.close();
        });
    server.start();
    try {
      var brave =
          new BraveSearchProvider(
              "K",
              "http://127.0.0.1:" + server.getAddress().getPort(),
              Duration.ZERO,
              Duration.ofMillis(10),
              1);
      FakeWeb web = new FakeWeb();
      new WebsiteMatcher(web, brave, web, new MatchCache(dir), MatcherConfig.defaults())
          .match(new CompanyRef("12345678", "Zorbex Machines s.r.o."));
    } finally {
      server.stop(0);
    }
    JsonNode file = JsonMapper.builder().build().readTree(Files.readString(onlySearchFile(dir)));
    assertThat(file.path("provider").asString("")).isEqualTo("brave");
    assertThat(file.path("hits").get(0).path("url").asString("")).isEqualTo("https://a.cz/");
    JsonNode raw = file.path("raw");
    assertThat(raw.isObject()).isTrue();
    assertThat(raw.path("web").path("results").get(0).path("description").asString(""))
        .isEqualTo("Popis firmy A");
    assertThat(raw.path("query").path("original").asString("")).isEqualTo("q");
    // the matcher result file stays unchanged in shape and version
    assertThat(WebsiteMatcher.VERSION).isEqualTo(4);
  }

  @Test
  void oldFormatFilesStillRead() throws Exception {
    MatchCache cache = new MatchCache(dir);
    cache.putSearch("fake", "q", List.of(new SearchHit("https://a.cz", "A")));
    Path f = onlySearchFile(dir);
    assertThat(Files.readString(f)).doesNotContain("\"raw\" : {");
    Files.writeString(
        f,
        "{\"provider\":\"fake\",\"query\":\"q\",\"hits\":[{\"url\":\"https://b.cz\",\"title\":\"B\"}]}");
    assertThat(cache.getSearch("fake", "q"))
        .hasValueSatisfying(h -> assertThat(h).containsExactly(new SearchHit("https://b.cz", "B")));
  }

  @Test
  void captureIsClearedBetweenSearches() {
    RawResponseCapture.set("{}");
    assertThat(RawResponseCapture.take()).isEqualTo("{}");
    assertThat(RawResponseCapture.take()).isNull();
  }
}
