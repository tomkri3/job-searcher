package cz.jobsearcher.app.ui;

import cz.jobsearcher.app.AppProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Tracks visits in two cookies (epoch seconds): the start of the current visit and of the previous
 * one. A page request more than 3 hours after the current visit started (or the first one) starts a
 * new visit: previous := current start, current start := now.
 */
@Component
class VisitInterceptor implements HandlerInterceptor {
  static final String ATTRIBUTE = "ui.visit";
  static final String CURRENT = "js_cur";
  static final String PREVIOUS = "js_prev";
  static final Duration VISIT_GAP = Duration.ofHours(3);
  private static final Duration KEEP = Duration.ofDays(400);

  private final Clock clock;
  private final boolean secure;

  VisitInterceptor(Clock clock, AppProperties properties) {
    this.clock = clock;
    this.secure = properties.ui() != null && properties.ui().cookieSecure();
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    if (!"GET".equals(request.getMethod())) {
      return true;
    }
    Instant now = clock.instant();
    Instant current = read(request, CURRENT);
    Instant previous = read(request, PREVIOUS);
    if (current == null || Duration.between(current, now).compareTo(VISIT_GAP) > 0) {
      previous = current;
      current = now;
      add(response, CURRENT, current);
      if (previous != null) {
        add(response, PREVIOUS, previous);
      }
    }
    request.setAttribute(ATTRIBUTE, new Visit(previous));
    return true;
  }

  private static Instant read(HttpServletRequest request, String name) {
    if (request.getCookies() == null) {
      return null;
    }
    for (Cookie c : request.getCookies()) {
      if (c.getName().equals(name)) {
        try {
          return Instant.ofEpochSecond(Long.parseLong(c.getValue()));
        } catch (NumberFormatException | java.time.DateTimeException e) {
          return null;
        }
      }
    }
    return null;
  }

  private void add(HttpServletResponse response, String name, Instant value) {
    response.addHeader(
        HttpHeaders.SET_COOKIE,
        ResponseCookie.from(name, Long.toString(value.getEpochSecond()))
            .path("/")
            .httpOnly(true)
            .secure(secure)
            .sameSite("Strict")
            .maxAge(KEEP)
            .build()
            .toString());
  }
}
