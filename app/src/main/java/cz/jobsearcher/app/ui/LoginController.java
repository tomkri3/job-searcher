package cz.jobsearcher.app.ui;

import cz.jobsearcher.app.AppProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
class LoginController {
  private static final String DEFAULT_USERNAME = "hledani-prace";

  private final AppProperties.Ui ui;
  private final LoginThrottle throttle;

  LoginController(AppProperties properties, LoginThrottle throttle) {
    this.ui = properties.ui();
    this.throttle = throttle;
  }

  @GetMapping(UiPaths.LOGIN)
  String form(HttpServletRequest request) {
    return loggedIn(request) ? "redirect:/" : "login";
  }

  @PostMapping(UiPaths.LOGIN)
  String login(
      @RequestParam(name = "heslo", defaultValue = "") String password,
      @RequestParam(name = "uzivatel", defaultValue = "") String username,
      HttpServletRequest request,
      Model model,
      jakarta.servlet.http.HttpServletResponse response) {
    // The username is only there for the browser's password manager; it is never checked.
    model.addAttribute("uzivatel", username.isBlank() ? DEFAULT_USERNAME : username);
    String address = request.getRemoteAddr();
    if (throttle.isLocked(address)) {
      response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
      model.addAttribute("error", "Příliš mnoho pokusů. Zkuste to znovu za minutu.");
      return "login";
    }
    if (!matches(password)) {
      throttle.recordFailure(address);
      response.setStatus(
          throttle.isLocked(address)
              ? HttpStatus.TOO_MANY_REQUESTS.value()
              : HttpStatus.UNAUTHORIZED.value());
      model.addAttribute(
          "error",
          throttle.isLocked(address)
              ? "Příliš mnoho pokusů. Zkuste to znovu za minutu."
              : "Heslo není správné.");
      return "login";
    }
    throttle.reset(address);
    var old = request.getSession(false);
    if (old != null) {
      old.invalidate(); // a fresh session id after login
    }
    request.getSession(true).setAttribute(UiAccessFilter.SESSION_USER, "ui");
    return "redirect:/";
  }

  @PostMapping("/odhlaseni")
  String logout(HttpServletRequest request) {
    var session = request.getSession(false);
    if (session != null) {
      session.invalidate();
    }
    return "redirect:" + UiPaths.LOGIN;
  }

  private static boolean loggedIn(HttpServletRequest request) {
    var s = request.getSession(false);
    return s != null && s.getAttribute(UiAccessFilter.SESSION_USER) != null;
  }

  /** Constant time: compares digests, so neither content nor length leaks. */
  private boolean matches(String candidate) {
    try {
      var sha = MessageDigest.getInstance("SHA-256");
      byte[] a = sha.digest(ui.password().getBytes(StandardCharsets.UTF_8));
      byte[] b = sha.digest(candidate.getBytes(StandardCharsets.UTF_8));
      return MessageDigest.isEqual(a, b);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
