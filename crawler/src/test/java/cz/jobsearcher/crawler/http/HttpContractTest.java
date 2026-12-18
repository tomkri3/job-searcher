package cz.jobsearcher.crawler.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Behaviour of the HTTP value types. */
class HttpContractTest {

  private static final URI URI_A = URI.create("https://example.com/a/b/");

  @Test
  void headersAreCaseInsensitive() {
    HttpResponse r =
        new HttpResponse(
            200,
            URI_A,
            null,
            null,
            Map.of("content-type", List.of("text/html"), "X-Robots-Tag", List.of("a", "b")),
            null);
    assertThat(r.header("Content-Type")).contains("text/html");
    assertThat(r.header("x-robots-tag")).contains("a");
    assertThat(r.headers().get("X-ROBOTS-TAG")).containsExactly("a", "b");
    assertThat(r.header("Location")).isEmpty();
    assertThat(r.finalUri()).isEqualTo(URI_A);
    assertThat(r.redirects()).isEmpty();
    assertThat(r.body()).isEmpty();
  }

  @Test
  void textUsesTheContentTypeCharset() {
    byte[] cp1250 = "Žluťoučký kůň".getBytes(Charset.forName("windows-1250"));
    HttpResponse r =
        new HttpResponse(
            200,
            URI_A,
            URI_A,
            List.of(),
            Map.of("Content-Type", List.of("text/html; charset=\"windows-1250\"")),
            cp1250);
    assertThat(r.text()).isEqualTo("Žluťoučký kůň");

    HttpResponse utf8 =
        new HttpResponse(200, URI_A, URI_A, List.of(), Map.of(), "Příliš".getBytes());
    assertThat(utf8.text()).isEqualTo("Příliš");
  }

  @Test
  void fetchOptions() {
    assertThat(FetchOptions.DEFAULT.followRedirects()).isTrue();
    assertThat(FetchOptions.NO_REDIRECTS.followRedirects()).isFalse();
    FetchOptions json = FetchOptions.DEFAULT.withHeader("Accept", "application/json");
    assertThat(json.headers()).containsEntry("Accept", "application/json");
    assertThat(FetchOptions.DEFAULT.headers()).isEmpty();
    assertThat(new FetchOptions(true, null).headers()).isEmpty();
  }
}
