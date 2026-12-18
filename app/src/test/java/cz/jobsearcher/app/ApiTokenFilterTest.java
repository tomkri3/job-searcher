package cz.jobsearcher.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiTokenFilterTest {
  static final String TOKEN = "0123456789abcdef-test-token";

  private final ApiTokenFilter filter = filter(TOKEN);

  static ApiTokenFilter filter(String token) {
    return new ApiTokenFilter(
        new AppProperties(
            new AppProperties.Api(token),
            new AppProperties.Upload(1000, 10, 1000, 1000),
            new AppProperties.Ui("", false, null, null, null)));
  }

  private int status(String uri, String authorization) throws Exception {
    var req = new MockHttpServletRequest("GET", uri);
    req.setRequestURI(uri);
    if (authorization != null) {
      req.addHeader("Authorization", authorization);
    }
    var res = new MockHttpServletResponse();
    var chain = new MockFilterChain();
    filter.doFilter(req, res, chain);
    return chain.getRequest() != null ? HttpServletResponse.SC_OK : res.getStatus();
  }

  @Test
  void refusesWithoutOrWithWrongToken() throws Exception {
    assertThat(status("/api/data/summary", null)).isEqualTo(401);
    assertThat(status("/api/data/summary", "Bearer wrong-token-value-xx")).isEqualTo(401);
    assertThat(status("/api/data/summary", "Bearer")).isEqualTo(401);
    assertThat(status("/api/data/summary", "Basic " + TOKEN)).isEqualTo(401);
    assertThat(status("/api/data/summary", TOKEN)).isEqualTo(401);
    assertThat(status("/api/data/summary", "Bearer " + TOKEN + "x")).isEqualTo(401);
    assertThat(status("/api/data/summary", "Bearer " + TOKEN.substring(1))).isEqualTo(401);
  }

  @Test
  void acceptsTheTokenAndIsCaseInsensitiveOnTheScheme() throws Exception {
    assertThat(status("/api/data/summary", "Bearer " + TOKEN)).isEqualTo(200);
    assertThat(status("/api/data/summary", "bearer " + TOKEN)).isEqualTo(200);
  }

  @Test
  void onlyHealthIsOpen() throws Exception {
    assertThat(status("/actuator/health", null)).isEqualTo(200);
    assertThat(status("/actuator/health/liveness", null)).isEqualTo(200);
    assertThat(status("/actuator/info", null)).isEqualTo(401);
    assertThat(status("/actuator/healthz", null)).isEqualTo(401);
    assertThat(status("/nope", null)).isEqualTo(401);
    assertThat(status("/ui", null)).isEqualTo(401);
    assertThat(status("/nabidka", null)).isEqualTo(401);
    assertThat(status("/nabidka/abc", null)).isEqualTo(401);
    assertThat(status("/nabidka/1/other", null)).isEqualTo(401);
    assertThat(status("/assets/", null)).isEqualTo(401);
    assertThat(status("/administrace", null)).isEqualTo(401);
    assertThat(status("/api/nothing-here", null)).isEqualTo(401);
  }

  @Test
  void knownUiPathsAreLeftToTheUiLogin_noBearerNeeded_andNothingElseIs() throws Exception {
    for (String ui :
        new String[] {
          "/",
          "/ulozene",
          "/odpovezeno",
          "/skryte",
          "/admin",
          "/prihlaseni",
          "/odhlaseni",
          "/nabidka/12",
          "/nabidka/12/stav",
          "/nabidka/12/poznamka",
          "/assets/app.css"
        }) {
      assertThat(status(ui, null)).as(ui).isEqualTo(200);
    }
    // the API prefix is never a UI path
    assertThat(status("/api/data/summary", null)).isEqualTo(401);
    assertThat(status("/api/", null)).isEqualTo(401);
    assertThat(status("/api/data/summary", "Bearer wrong-token-value-xx")).isEqualTo(401);
  }

  @Test
  void oddPathsAreNeverAuthorised() throws Exception {
    assertThat(status("/actuator/health/../env", null)).isEqualTo(401);
    assertThat(status("/api//data/summary", "Bearer " + TOKEN)).isEqualTo(401);
    assertThat(status("/api/data;x/summary", "Bearer " + TOKEN)).isEqualTo(401);
    assertThat(status("/actuator/health%2f..", null)).isEqualTo(401);
    assertThat(status("/assets/../api/data/summary", null)).isEqualTo(401);
    assertThat(status("/nabidka/1;x", null)).isEqualTo(401);
    assertThat(status("//", null)).isEqualTo(401);
  }

  @Test
  void refusesToStartWithAMissingOrWeakToken() {
    for (String bad : new String[] {null, "", "   ", "change-me", "CHANGE-ME", "short-token"}) {
      assertThatThrownBy(() -> filter(bad))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("JOBSEARCHER_API_TOKEN");
    }
  }
}
