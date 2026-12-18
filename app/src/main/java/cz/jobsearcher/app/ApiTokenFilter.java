package cz.jobsearcher.app;

import cz.jobsearcher.app.ui.UiPaths;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Requires {@code Authorization: Bearer <JOBSEARCHER_API_TOKEN>} on every request except the health
 * endpoint ({@code /actuator/health} and its sub-paths). Constant-time comparison; 401 also for
 * paths that do not exist; fails closed on odd paths. The known UI paths ({@link UiPaths}) are
 * passed on to the UI's own password login instead; the bearer token never opens them. The app
 * refuses to start when the token is blank, {@code change-me} or shorter than {@value #MIN_LENGTH}
 * characters. Same scheme as property-tracker's filter.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiTokenFilter extends OncePerRequestFilter {

  /** Shortest accepted token. */
  public static final int MIN_LENGTH = 16;

  private static final String HEALTH = "/actuator/health";
  private static final String BEARER = "bearer ";

  private final byte[] token;

  public ApiTokenFilter(AppProperties properties) {
    this.token = requireToken(properties.api() == null ? null : properties.api().token());
  }

  static byte[] requireToken(String value) {
    String v = value == null ? "" : value.strip();
    String problem = null;
    if (v.isEmpty()) {
      problem = "blank";
    } else if (v.toLowerCase(Locale.ROOT).equals("change-me")) {
      problem = "still 'change-me'";
    } else if (v.length() < MIN_LENGTH) {
      problem = "shorter than " + MIN_LENGTH + " characters";
    }
    if (problem != null) {
      throw new IllegalStateException(
          "JOBSEARCHER_API_TOKEN (jobsearcher.api.token) is "
              + problem
              + ". Set a real value in .env, e.g. from"
              + " python3 -c \"import secrets; print(secrets.token_urlsafe(32))\".");
    }
    return v.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = plainPath(request);
    if (isHealth(path)
        || (path != null && UiPaths.isUi(path)) // the UI has its own login (UiAccessFilter)
        || (path != null && hasValidToken(request))) {
      chain.doFilter(request, response);
      return;
    }
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    response.setHeader("WWW-Authenticate", "Bearer");
    response.setContentType("application/json");
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getWriter().write("{\"status\":401,\"error\":\"unauthorized\"}");
  }

  static boolean isHealth(String path) {
    return path != null && (path.equals(HEALTH) || path.startsWith(HEALTH + "/"));
  }

  /** The request path without the context path, or null if it is odd (never authorised). */
  public static String plainPath(HttpServletRequest request) {
    String uri = request.getRequestURI();
    String context = request.getContextPath();
    if (uri == null || (context != null && !uri.startsWith(context))) {
      return null;
    }
    String path = context == null ? uri : uri.substring(context.length());
    if (path.contains("..")
        || path.contains("//")
        || path.contains(";")
        || path.contains("%")
        || path.contains("\\")) {
      return null;
    }
    return path;
  }

  private boolean hasValidToken(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    if (header == null || header.length() <= BEARER.length()) {
      return false;
    }
    if (!header.substring(0, BEARER.length()).toLowerCase(Locale.ROOT).equals(BEARER)) {
      return false;
    }
    byte[] provided = header.substring(BEARER.length()).strip().getBytes(StandardCharsets.UTF_8);
    return MessageDigest.isEqual(token, provided);
  }
}
