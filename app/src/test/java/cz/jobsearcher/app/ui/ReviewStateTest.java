package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

class ReviewStateTest extends UiTestBase {
  MockHttpSession session;
  long job;

  @BeforeEach
  void init() throws Exception {
    seed.town("999999", "Testov");
    job = seed.job(Seed.ad().title("Referent"));
    session = login();
  }

  private String state() {
    var l = jdbc.queryForList("select state from job_review where job_id = ?", String.class, job);
    return l.isEmpty() ? null : l.get(0);
  }

  @Test
  void statesToggleAndRedirectBack() throws Exception {
    String url = "/nabidka/" + job + "/stav";
    mvc.perform(
            UiTestBase.post(url)
                .session(session)
                .param("stav", "saved")
                .param("zpet", "/?q=x&mzda=1"))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl("/?q=x&mzda=1"));
    assertThat(state()).isEqualTo("saved");

    // applied replaces saved; the same button again clears it
    mvc.perform(UiTestBase.post(url).session(session).param("stav", "applied"));
    assertThat(state()).isEqualTo("applied");
    mvc.perform(UiTestBase.post(url).session(session).param("stav", "applied"))
        .andExpect(redirectedUrl("/nabidka/" + job));
    assertThat(state()).isNull();

    mvc.perform(UiTestBase.post(url).session(session).param("stav", "hidden"));
    assertThat(state()).isEqualTo("hidden");
    // hidden jobs are gone from Nabídky and "Vrátit" brings them back
    var offers =
        mvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/")
                    .session(session))
            .andReturn();
    assertThat(offers.getResponse().getContentAsString()).doesNotContain("Referent");
    mvc.perform(UiTestBase.post(url).session(session).param("stav", "hidden"));
    assertThat(state()).isNull();
  }

  @Test
  void unknownStateOrJobIsRejected() throws Exception {
    mvc.perform(
            UiTestBase.post("/nabidka/" + job + "/stav").session(session).param("stav", "bogus"))
        .andExpect(status().isBadRequest());
    mvc.perform(UiTestBase.post("/nabidka/987654/stav").session(session).param("stav", "saved"))
        .andExpect(status().isBadRequest());
    assertThat(state()).isNull();
  }

  @Test
  void backAddressMustBeALocalPath() throws Exception {
    String url = "/nabidka/" + job + "/stav";
    for (String evil :
        new String[] {"//evil.example/x", "https://evil.example", "/\\evil.example", "x"}) {
      mvc.perform(UiTestBase.post(url).session(session).param("stav", "saved").param("zpet", evil))
          .andExpect(redirectedUrl("/nabidka/" + job));
    }
  }

  @Test
  void noteIsSavedKeptAcrossStatesAndCleared() throws Exception {
    String note = "/nabidka/" + job + "/poznamka";
    mvc.perform(UiTestBase.post(note).session(session).param("poznamka", "  Zavolat v pondělí "))
        .andExpect(redirectedUrl("/nabidka/" + job));
    assertThat(
            jdbc.queryForObject("select note from job_review where job_id = ?", String.class, job))
        .isEqualTo("Zavolat v pondělí");
    mvc.perform(
        UiTestBase.post("/nabidka/" + job + "/stav").session(session).param("stav", "saved"));
    assertThat(
            jdbc.queryForObject("select note from job_review where job_id = ?", String.class, job))
        .isEqualTo("Zavolat v pondělí");
    mvc.perform(UiTestBase.post(note).session(session).param("poznamka", "  "));
    assertThat(
            jdbc.queryForObject("select note from job_review where job_id = ?", String.class, job))
        .isNull();
    assertThat(state()).isEqualTo("saved");
  }

  @Test
  void aPostFromAnotherOriginIsRejected() throws Exception {
    String url = "/nabidka/" + job + "/stav";
    java.util.function.Supplier<
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder>
        base =
            () ->
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                    .session(session)
                    .param("stav", "saved")
                    .header("Host", "localhost");
    mvc.perform(base.get().header("Origin", "http://evil.example"))
        .andExpect(status().isForbidden());
    mvc.perform(base.get().header("Origin", "http://localhost.evil.example"))
        .andExpect(status().isForbidden());
    mvc.perform(base.get().header("Origin", "null")).andExpect(status().isForbidden());
    mvc.perform(base.get().header("Referer", "http://evil.example/page"))
        .andExpect(status().isForbidden());
    mvc.perform(base.get()).andExpect(status().isForbidden()); // neither header
    mvc.perform(base.get().header("Origin", "http://localhost:9999"))
        .andExpect(status().isForbidden());
    assertThat(state()).isNull();

    // Referer of the same host is accepted when there is no Origin
    mvc.perform(base.get().header("Referer", "http://localhost/nabidka/" + job))
        .andExpect(status().isFound());
    assertThat(state()).isEqualTo("saved");
  }

  @Test
  void aPostWithoutASessionGoesToTheLoginPageAndChangesNothing() throws Exception {
    mvc.perform(UiTestBase.post("/nabidka/" + job + "/stav").param("stav", "saved"))
        .andExpect(status().isFound())
        .andExpect(header().string("Location", "/prihlaseni"));
    assertThat(state()).isNull();
  }
}
