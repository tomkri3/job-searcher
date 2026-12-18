package cz.jobsearcher.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Login on a real embedded Tomcat: MockMvc cannot show that the container rewrites redirects with a
 * session id ({@code ;jsessionid=}), which {@code ApiTokenFilter} would answer with 401.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "jobsearcher.api.token=0123456789abcdef-test-token",
      "jobsearcher.ui.password=correct-horse-battery"
    })
class RealServerLoginTest {
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
          DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));

  static {
    PG.start();
  }

  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", PG::getJdbcUrl);
    r.add("spring.datasource.username", PG::getUsername);
    r.add("spring.datasource.password", PG::getPassword);
  }

  @Value("${local.server.port}")
  int port;

  @Test
  void loginRedirectsToPlainSlashAndTheSessionCookieOpensIt() throws Exception {
    var cookies = new CookieManager();
    var http =
        HttpClient.newBuilder()
            .cookieHandler(cookies)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    String base = "http://localhost:" + port;
    var login =
        http.send(
            HttpRequest.newBuilder(URI.create(base + "/prihlaseni"))
                .header("Origin", base)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("heslo=correct-horse-battery"))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(login.statusCode()).isEqualTo(302);
    assertThat(login.headers().firstValue("Location")).contains("/");
    assertThat(login.headers().firstValue("Location").orElse("")).doesNotContain("jsessionid");
    assertThat(login.headers().allValues("Set-Cookie"))
        .anyMatch(c ->
            c.startsWith("JSESSIONID=") && c.contains("HttpOnly") && c.contains("SameSite=Strict"));

    var page =
        http.send(
            HttpRequest.newBuilder(URI.create(base + "/")).build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(page.statusCode()).isEqualTo(200);
    assertThat(page.body()).contains("Hledání práce");
  }
}
