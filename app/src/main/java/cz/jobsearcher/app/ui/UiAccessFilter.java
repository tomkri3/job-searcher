package cz.jobsearcher.app.ui;

import cz.jobsearcher.app.ApiTokenFilter;
import cz.jobsearcher.app.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Guards the UI paths ({@link UiPaths}), after {@code ApiTokenFilter} has let them through: 503
 * when no usable UI password is configured; for a POST, the Origin (else Referer) host must equal
 * the request host (on top of the SameSite=Strict cookie); everything except the login page and the
 * static assets needs a logged-in session.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class UiAccessFilter extends OncePerRequestFilter {

  /** Session attribute set by a successful login. */
  public static final String SESSION_USER = "ui.user";

  private final AppProperties.Ui ui;

  public UiAccessFilter(AppProperties properties) {
    this.ui =
        properties.ui() == null
            ? new AppProperties.Ui(null, false, null, null, null)
            : properties.ui();
    if (!ui.password().isEmpty() && !ui.enabled()) {
      LoggerFactory.getLogger(UiAccessFilter.class)
          .warn(
              "JOBSEARCHER_UI_PASSWORD is shorter than {} characters: the web UI is disabled",
              AppProperties.Ui.MIN_PASSWORD);
    }
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = ApiTokenFilter.plainPath(request);
    if (path == null || !UiPaths.isUi(path)) {
      chain.doFilter(request, response);
      return;
    }
    if (!ui.enabled()) {
      plain(
          response,
          HttpServletResponse.SC_SERVICE_UNAVAILABLE,
          "Webové rozhraní není nastaveno. Správce musí nastavit heslo"
              + " (JOBSEARCHER_UI_PASSWORD, alespoň "
              + AppProperties.Ui.MIN_PASSWORD
              + " znaků).");
      return;
    }
    if ("POST".equals(request.getMethod()) && !sameOrigin(request)) {
      plain(response, HttpServletResponse.SC_FORBIDDEN, "Požadavek z cizího původu byl zamítnut.");
      return;
    }
    if (!UiPaths.isPublic(path) && !loggedIn(request)) {
      response.sendRedirect(request.getContextPath() + UiPaths.LOGIN);
      return;
    }
    chain.doFilter(request, response);
  }

  private static boolean loggedIn(HttpServletRequest request) {
    HttpSession session = request.getSession(false);
    return session != null && session.getAttribute(SESSION_USER) != null;
  }

  /** The Origin header if present, else the Referer, must name the host the request was sent to. */
  static boolean sameOrigin(HttpServletRequest request) {
    String source = request.getHeader("Origin");
    if (source == null) {
      source = request.getHeader("Referer");
    }
    if (source == null) {
      return false;
    }
    String authority;
    try {
      authority = URI.create(source).getAuthority();
    } catch (IllegalArgumentException e) {
      return false;
    }
    String host = request.getHeader("Host");
    if (host == null) {
      int port = request.getServerPort();
      boolean standard = port == 80 || port == 443;
      host = request.getServerName() + (standard ? "" : ":" + port);
    }
    return authority != null && authority.equalsIgnoreCase(host);
  }

  private static void plain(HttpServletResponse response, int status, String text)
      throws IOException {
    response.setStatus(status);
    response.setContentType("text/plain");
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getWriter().write(text);
  }
}
