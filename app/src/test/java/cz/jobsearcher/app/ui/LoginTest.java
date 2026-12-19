package cz.jobsearcher.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

class LoginTest extends UiTestBase {
  private static final AtomicInteger ADDR = new AtomicInteger(100);

  private String ip() {
    return "10.2.0." + ADDR.incrementAndGet();
  }

  private MvcResult attempt(String ip, String password) throws Exception {
    return mvc.perform(
            UiTestBase.post("/prihlaseni")
                .param("heslo", password)
                .with(r -> {
                  r.setRemoteAddr(ip);
                  return r;
                }))
        .andReturn();
  }

  @Test
  void loginPageIsCzechAndOpen() throws Exception {
    var r = mvc.perform(get("/prihlaseni")).andReturn();
    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    assertThat(r.getResponse().getContentAsString())
        .contains("Přihlášení")
        .contains("type=\"password\"");
    // the assets of the login page need no session
    assertThat(mvc.perform(get("/assets/app.css")).andReturn().getResponse().getStatus())
        .isEqualTo(200);
  }

  @Test
  void loginPageHasUsernameAndPasswordFieldsForPasswordManagers() throws Exception {
    String html = mvc.perform(get("/prihlaseni")).andReturn().getResponse().getContentAsString();
    assertThat(html)
        .contains("name=\"uzivatel\"")
        .contains("autocomplete=\"username\"")
        .contains("value=\"hledani-prace\"")
        .contains("autocomplete=\"current-password\"")
        .contains("for=\"uzivatel\"")
        .contains("for=\"heslo\"")
        .doesNotContain("readonly");
  }

  @Test
  void loginWorksWithAndWithoutAUsername() throws Exception {
    var withUser =
        mvc.perform(
                UiTestBase.post("/prihlaseni")
                    .param("heslo", PASSWORD)
                    .param("uzivatel", "kdokoli")
                    .with(r -> {
                      r.setRemoteAddr(ip());
                      return r;
                    }))
            .andReturn();
    assertThat(withUser.getResponse().getStatus()).isEqualTo(302);
    assertThat(attempt(ip(), PASSWORD).getResponse().getStatus()).isEqualTo(302);
  }

  @Test
  void aWrongPasswordRendersTheSubmittedUsernameOrTheDefault() throws Exception {
    var custom =
        mvc.perform(
                UiTestBase.post("/prihlaseni")
                    .param("heslo", "wrong")
                    .param("uzivatel", "tom")
                    .with(r -> {
                      r.setRemoteAddr(ip());
                      return r;
                    }))
            .andReturn()
            .getResponse();
    assertThat(custom.getStatus()).isEqualTo(401);
    assertThat(custom.getContentAsString()).contains("value=\"tom\"");
    var blank =
        mvc.perform(
                UiTestBase.post("/prihlaseni")
                    .param("heslo", "wrong")
                    .param("uzivatel", " ")
                    .with(r -> {
                      r.setRemoteAddr(ip());
                      return r;
                    }))
            .andReturn()
            .getResponse();
    assertThat(blank.getContentAsString()).contains("value=\"hledani-prace\"");
  }

  @Test
  void everyUiPathNeedsALogin() throws Exception {
    for (String path :
        new String[] {"/", "/ulozene", "/odpovezeno", "/skryte", "/admin", "/nabidka/1"}) {
      var r = mvc.perform(get(path)).andReturn().getResponse();
      assertThat(r.getStatus()).as(path).isEqualTo(302);
      assertThat(r.getHeader("Location")).as(path).isEqualTo("/prihlaseni");
    }
  }

  @Test
  void successOpensASessionWithSafeCookie() throws Exception {
    MvcResult ok = attempt(ip(), PASSWORD);
    assertThat(ok.getResponse().getStatus()).isEqualTo(302);
    assertThat(ok.getResponse().getHeader("Location")).isEqualTo("/");
    var session = ok.getRequest().getSession(false);
    assertThat(session).isNotNull();
    assertThat(
            mvc.perform(get("/").session((org.springframework.mock.web.MockHttpSession) session))
                .andReturn()
                .getResponse()
                .getStatus())
        .isEqualTo(200);
  }

  @Test
  void aWrongPasswordIsRefused() throws Exception {
    for (String bad : new String[] {"wrong", "", PASSWORD + "x", PASSWORD.substring(1)}) {
      MvcResult r = attempt(ip(), bad);
      assertThat(r.getResponse().getStatus()).as(bad).isEqualTo(401);
      assertThat(r.getResponse().getContentAsString()).contains("Heslo není správné.");
      var s = r.getRequest().getSession(false);
      assertThat(s == null || s.getAttribute(UiAccessFilter.SESSION_USER) == null).isTrue();
    }
  }

  @Test
  void afterFiveFailuresFromOneAddressLoginsAreRefusedEvenWithTheRightPassword() throws Exception {
    String ip = ip();
    for (int i = 0; i < 4; i++) {
      assertThat(attempt(ip, "nope-" + i).getResponse().getStatus()).isEqualTo(401);
    }
    assertThat(attempt(ip, "nope-5").getResponse().getStatus()).isEqualTo(429);
    MvcResult locked = attempt(ip, PASSWORD);
    assertThat(locked.getResponse().getStatus()).isEqualTo(429);
    assertThat(locked.getResponse().getContentAsString()).contains("Příliš mnoho pokusů");
    // another address is not affected
    assertThat(attempt(ip(), PASSWORD).getResponse().getStatus()).isEqualTo(302);
  }

  @Test
  void throttleReleasesAfterAMinute() {
    var now = new java.util.concurrent.atomic.AtomicReference<>(NOW);
    var clock =
        new java.time.Clock() {
          public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
          }

          public java.time.Clock withZone(java.time.ZoneId z) {
            return this;
          }

          public java.time.Instant instant() {
            return now.get();
          }
        };
    var throttle = new LoginThrottle(clock);
    for (int i = 0; i < 5; i++) {
      throttle.recordFailure("a");
    }
    assertThat(throttle.isLocked("a")).isTrue();
    now.set(NOW.plusSeconds(59));
    assertThat(throttle.isLocked("a")).isTrue();
    now.set(NOW.plusSeconds(61));
    assertThat(throttle.isLocked("a")).isFalse();
    // old failures do not accumulate across the lock
    throttle.recordFailure("a");
    assertThat(throttle.isLocked("a")).isFalse();
  }

  @Test
  void logoutEndsTheSession() throws Exception {
    var session = login();
    var r = mvc.perform(UiTestBase.post("/odhlaseni").session(session)).andReturn().getResponse();
    assertThat(r.getStatus()).isEqualTo(302);
    assertThat(session.isInvalid()).isTrue();
    assertThat(mvc.perform(get("/")).andReturn().getResponse().getStatus()).isEqualTo(302);
  }

  @Test
  void loginPostFromAnotherOriginIsRejected() throws Exception {
    var r =
        mvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                        "/prihlaseni")
                    .header("Host", "localhost")
                    .header("Origin", "http://evil.example")
                    .param("heslo", PASSWORD))
            .andReturn()
            .getResponse();
    assertThat(r.getStatus()).isEqualTo(403);
  }

  @Test
  void theBearerTokenDoesNotOpenUiPathsAndASessionDoesNotOpenTheApi() throws Exception {
    var bearer = "Bearer " + TOKEN;
    var ui = mvc.perform(get("/").header("Authorization", bearer)).andReturn().getResponse();
    assertThat(ui.getStatus()).isEqualTo(302);
    var session = login();
    var api = mvc.perform(get("/api/data/summary").session(session)).andReturn().getResponse();
    assertThat(api.getStatus()).isEqualTo(401);
    // unknown paths stay closed for a logged-in browser too
    assertThat(mvc.perform(get("/nope").session(session)).andReturn().getResponse().getStatus())
        .isEqualTo(401);
    assertThat(
            mvc.perform(get("/api/data/summary").header("Authorization", bearer))
                .andReturn()
                .getResponse()
                .getStatus())
        .isEqualTo(200);
  }
}
