package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import cz.jobsearcher.app.imports.ImportService;
import cz.jobsearcher.app.imports.ImportService.Outcome;
import cz.jobsearcher.app.imports.ImportService.Status;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The manual import button: session and same-origin first, then the service is asked. */
class AdminImportTriggerTest extends UiTestBase {
  @MockitoBean ImportService importer;

  @Test
  void withoutASessionTheTriggerRedirectsToLoginAndStartsNothing() throws Exception {
    var r = mvc.perform(post("/admin/import")).andReturn().getResponse();
    assertThat(r.getStatus()).isEqualTo(302);
    assertThat(r.getHeader("Location")).isEqualTo("/prihlaseni");
    verify(importer, never()).startManual();
  }

  @Test
  void aCrossOriginOrOriginlessPostIsRejectedEvenWithASession() throws Exception {
    var session = login();
    var foreign =
        mvc.perform(
                post("/admin/import")
                    .with(r -> {
                      r.removeHeader("Origin");
                      r.addHeader("Origin", "http://evil.example");
                      return r;
                    })
                    .session(session))
            .andReturn()
            .getResponse();
    assertThat(foreign.getStatus()).isEqualTo(403);
    var none =
        mvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                        "/admin/import")
                    .header("Host", "localhost")
                    .session(session))
            .andReturn()
            .getResponse();
    assertThat(none.getStatus()).isEqualTo(403);
    verify(importer, never()).startManual();
  }

  @Test
  void aGetCannotStartAnImport() throws Exception {
    var session = login();
    mvc.perform(get("/admin/import").session(session));
    verify(importer, never()).startManual();
  }

  @Test
  void aSameOriginPostWithASessionStartsTheImportAndRedirectsToTheAdminPage() throws Exception {
    when(importer.startManual()).thenReturn(new Outcome(Status.STARTED, "import started", null));
    var session = login();
    var r = mvc.perform(post("/admin/import").session(session)).andReturn().getResponse();
    assertThat(r.getStatus()).isEqualTo(302);
    assertThat(r.getHeader("Location")).isEqualTo("/admin?import=spusteno");
    verify(importer).startManual();
  }

  @Test
  void aRefusedImportIsExplainedOnTheAdminPage() throws Exception {
    when(importer.startManual())
        .thenReturn(
            new Outcome(Status.NOT_CONFIGURED, "JOBSEARCHER_PRIVATE_CONFIG is not set", null));
    var session = login();
    var r = mvc.perform(post("/admin/import").session(session)).andReturn().getResponse();
    assertThat(r.getHeader("Location")).isEqualTo("/admin?import=nenastaveno");
    String html =
        mvc.perform(get("/admin?import=nenastaveno").session(session))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(html).contains("chybí soukromá konfigurace");
    // an unknown code shows nothing (no reflected text)
    String other =
        mvc.perform(get("/admin?import=<script>").session(session))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(other).doesNotContain("<script>").doesNotContain("class=\"notice\"");
  }

  @Test
  void theButtonIsEnabledOnlyWhenTheImportIsOn() throws Exception {
    var session = login();
    String off =
        mvc.perform(get("/admin").session(session)).andReturn().getResponse().getContentAsString();
    assertThat(off).contains("Spustit import teď").containsPattern("<button[^>]*disabled");
    when(importer.enabled()).thenReturn(true);
    String on =
        mvc.perform(get("/admin").session(session)).andReturn().getResponse().getContentAsString();
    assertThat(on).contains("Spustit import teď").doesNotContainPattern("<button[^>]*disabled");
  }
}
