package cz.jobsearcher.app.ui;

import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Shared PostGIS container, fixed clock, logged-in MockMvc helpers. Fictional data only. */
@SpringBootTest(
    properties = {
      "jobsearcher.api.token=" + UiTestBase.TOKEN,
      "jobsearcher.ui.password=" + UiTestBase.PASSWORD,
      "jobsearcher.ui.language-name=Testovací jazyk",
      "jobsearcher.ui.language-group-label=Nabídky s testovacím jazykem"
    })
@AutoConfigureMockMvc
@Import(UiTestBase.FixedClock.class)
abstract class UiTestBase {
  static final String TOKEN = "0123456789abcdef-test-token";
  static final String PASSWORD = "correct-horse-battery";

  /** 2026-12-18 10:00 in Prague. */
  static final Instant NOW = Instant.parse("2026-12-18T09:00:00Z");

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

  @TestConfiguration
  static class FixedClock {
    @Bean
    @Primary
    Clock testClock() {
      return Clock.fixed(NOW, ZoneId.of("Europe/Prague"));
    }
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  Seed seed;

  @BeforeEach
  void resetData() {
    seed = new Seed(jdbc);
    seed.reset();
  }

  /** A same-origin request, as a browser sends it. */
  static MockHttpServletRequestBuilder post(String url) {
    return MockMvcRequestBuilders.post(url)
        .header("Host", "localhost")
        .header("Origin", "http://localhost");
  }

  MockHttpSession login() throws Exception {
    MvcResult r =
        mvc.perform(
                post("/prihlaseni")
                    .param("heslo", PASSWORD)
                    .with(req -> {
                      req.setRemoteAddr("10.1.1." + (++addr % 250));
                      return req;
                    }))
            .andReturn();
    if (r.getResponse().getStatus() != 302) {
      throw new IllegalStateException("login failed: " + r.getResponse().getStatus());
    }
    return (MockHttpSession) r.getRequest().getSession(false);
  }

  private static int addr;

  /**
   * Cookies of a browser whose current visit began {@code hoursAgo}, previous one at {@code
   * previous}.
   */
  static Cookie[] visit(long hoursAgo, Instant previous) {
    var cur =
        new Cookie("js_cur", Long.toString(NOW.minusSeconds(hoursAgo * 3600).getEpochSecond()));
    if (previous == null) {
      return new Cookie[] {cur};
    }
    return new Cookie[] {cur, new Cookie("js_prev", Long.toString(previous.getEpochSecond()))};
  }
}
