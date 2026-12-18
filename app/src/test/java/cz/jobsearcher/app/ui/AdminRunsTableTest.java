package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;

class AdminRunsTableTest extends UiTestBase {
  @Test
  void showsUnchangedRunsRequestsCountsAndAresFigures() throws Exception {
    long loaded = seed.crawlRun("ok", "2026-12-17T05:00:00Z");
    jdbc.update(
        "update crawl_run set http_requests = 1, ares_lookups = 17, ares_requests = 19,"
            + " ares_errors = 2, triggered_by = 'manual', ads_seen = 39000, ads_new = 5,"
            + " ads_changed = 3, ads_closed = 4 where id = ?",
        loaded);
    long unchanged = seed.crawlRun("ok", "2026-12-18T05:00:00Z");
    jdbc.update(
        "update crawl_run set http_requests = 1, unchanged = true, etag = '\"v1\"',"
            + " triggered_by = 'schedule', ads_seen = null, ads_new = null, ads_changed = null,"
            + " ads_closed = null where id = ?",
        unchanged);
    var session = login();
    String html =
        mvc.perform(get("/admin").session(session)).andReturn().getResponse().getContentAsString();
    assertThat(html)
        .contains("Beze změny (304)")
        .contains("Požadavky MPSV")
        .contains("Dotazy ARES")
        .contains("Chyby ARES");
    // newest first: the unchanged run, then the loaded one
    assertThat(html)
        .containsPattern(
            "<td>schedule</td>(?s:.*?)<td>ok</td>\\s*<td>ano</td>\\s*<td class=\"num\">1</td>")
        .containsPattern(
            "<td>manual</td>(?s:.*?)<td>ok</td>\\s*<td></td>\\s*<td class=\"num\">1</td>\\s*"
                + "<td class=\"num\">39000</td>\\s*<td class=\"num\">5</td>\\s*"
                + "<td class=\"num\">3</td>\\s*<td class=\"num\">4</td>\\s*"
                + "<td class=\"num\">17</td>\\s*<td class=\"num\">2</td>");
  }
}
