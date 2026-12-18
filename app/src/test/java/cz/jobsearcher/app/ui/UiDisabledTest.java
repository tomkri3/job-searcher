package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** No UI password (or one that is too short): the app starts, the UI answers 503, the API works. */
@SpringBootTest(
    properties = {"jobsearcher.api.token=" + UiTestBase.TOKEN, "jobsearcher.ui.password=short"})
@AutoConfigureMockMvc
class UiDisabledTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    UiTestBase.db(r);
  }

  @Autowired MockMvc mvc;

  @Test
  void everyUiPathAnswers503InCzech() throws Exception {
    for (String path :
        new String[] {
          "/",
          "/prihlaseni",
          "/ulozene",
          "/odpovezeno",
          "/skryte",
          "/admin",
          "/nabidka/1",
          "/assets/app.css"
        }) {
      var r = mvc.perform(get(path)).andReturn().getResponse();
      assertThat(r.getStatus()).as(path).isEqualTo(503);
      assertThat(r.getContentAsString()).as(path).contains("Webové rozhraní není nastaveno");
    }
    var post =
        mvc.perform(UiTestBase.post("/prihlaseni").param("heslo", "short"))
            .andReturn()
            .getResponse();
    assertThat(post.getStatus()).isEqualTo(503);
  }

  @Test
  void theApiKeepsWorking() throws Exception {
    assertThat(mvc.perform(get("/api/data/summary")).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    assertThat(
            mvc.perform(
                    get("/api/data/summary").header("Authorization", "Bearer " + UiTestBase.TOKEN))
                .andReturn()
                .getResponse()
                .getStatus())
        .isEqualTo(200);
    assertThat(mvc.perform(get("/actuator/health")).andReturn().getResponse().getStatus())
        .isEqualTo(200);
    assertThat(mvc.perform(get("/nope")).andReturn().getResponse().getStatus()).isEqualTo(401);
  }
}
