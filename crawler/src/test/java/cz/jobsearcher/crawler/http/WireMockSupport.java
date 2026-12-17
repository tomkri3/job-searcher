package cz.jobsearcher.crawler.http;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;

/**
 * WireMock helpers for client tests. The server binds to 127.0.0.1 and its {@link #baseUrl} uses
 * the host name {@code localhost}.
 */
final class WireMockSupport {

  private WireMockSupport() {}

  /** Starts a WireMock server on a random port. */
  static WireMockServer start() {
    WireMockServer server = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
    server.start();
    return server;
  }

  /** {@code http://localhost:<port>}, without a trailing slash. */
  static String baseUrl(WireMockServer server) {
    return "http://localhost:" + server.port();
  }

  /** Serves {@code body} as /robots.txt. */
  static void stubRobots(WireMockServer server, String body) {
    server.stubFor(
        get(urlEqualTo("/robots.txt"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/plain; charset=utf-8")
                    .withBody(body)));
  }

  /** A robots.txt that allows everything. */
  static void stubAllowAllRobots(WireMockServer server) {
    stubRobots(server, "User-agent: *\nDisallow:\n");
  }

  /** A redirect with {@code Location: location}. */
  static void stubRedirect(
      WireMockServer server, String pathAndQuery, int status, String location) {
    server.stubFor(
        get(urlEqualTo(pathAndQuery))
            .willReturn(aResponse().withStatus(status).withHeader("Location", location)));
  }

  /** An empty response with {@code status}. */
  static void stubStatus(WireMockServer server, String pathAndQuery, int status) {
    server.stubFor(get(urlEqualTo(pathAndQuery)).willReturn(aResponse().withStatus(status)));
  }

  /** Every request the server received, oldest first. */
  static List<LoggedRequest> requests(WireMockServer server) {
    return server.getAllServeEvents().reversed().stream().map(e -> e.getRequest()).toList();
  }
}
