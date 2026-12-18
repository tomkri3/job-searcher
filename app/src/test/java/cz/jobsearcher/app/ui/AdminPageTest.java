package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;

class AdminPageTest extends UiTestBase {
  @Test
  void showsRunsAndJobCountsByTierAndIsNotLinkedFromTheMenu() throws Exception {
    seed.town("999999", "Testov");
    long failed = seed.crawlRun("failed", "2026-12-16T05:00:00Z");
    jdbc.update("update crawl_run set error = 'boom' where id = ?", failed);
    seed.crawlRun("ok", "2026-12-17T05:00:00Z");
    seed.job(Seed.ad().title("A").tier(1).language(true, true));
    seed.job(Seed.ad().ico("00000002").title("B"));
    seed.job(Seed.ad().ico("00000003").title("C"));
    var session = login();
    String html =
        mvc.perform(get("/admin").session(session)).andReturn().getResponse().getContentAsString();
    assertThat(html)
        .contains("Posledních 30 běhů sběru")
        .contains("mpsv")
        .contains("boom")
        .contains("failed");
    assertThat(html).containsPattern("<td>1</td><td class=\"num\">1</td>");
    assertThat(html).containsPattern("<td>3</td><td class=\"num\">2</td>");

    String list =
        mvc.perform(get("/").session(session)).andReturn().getResponse().getContentAsString();
    assertThat(list).doesNotContain("/admin");
  }
}
