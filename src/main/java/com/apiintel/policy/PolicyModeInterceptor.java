package com.apiintel.policy;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Server-side enforcement of {@code READ_ONLY} (§55, F-55-01).
 *
 * <p>A {@link HandlerInterceptor} (registered for {@code /api/**} by
 * {@link PolicyWebConfig}) is the smallest mechanism that actually blocks:
 * it runs after authentication and before any controller, so every
 * mutating endpoint is covered at once instead of relying on each
 * controller remembering to check. Safe methods (GET/HEAD/OPTIONS) always
 * pass. Sign-in, sign-out, and CSRF token fetch are allowlisted — without
 * them a read-only deployment could not be signed into at all. Everything
 * else non-GET is refused with HTTP 403 naming the mode.
 *
 * <p>Note the allowlist deliberately does <em>not</em> include password
 * reset ({@code /api/auth/forgot-password},
 * {@code /api/auth/reset-password}): changing a password is a mutation,
 * and a read-only deployment refuses it. Admin-assisted reset remains the
 * path while the mode is active.
 */
@Component
public class PolicyModeInterceptor implements HandlerInterceptor {

  static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
  static final Set<String> ALLOWED_MUTATING_PATHS = Set.of("/api/login", "/api/logout", "/api/csrf");

  private final PolicyService policies;

  public PolicyModeInterceptor(PolicyService policies) {
    this.policies = policies;
  }

  @Override
  public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
      throws Exception {
    if (!policies.isActive(PolicyMode.READ_ONLY)) return true;
    if (SAFE_METHODS.contains(request.getMethod())) return true;
    String path = request.getRequestURI().substring(request.getContextPath().length());
    if (ALLOWED_MUTATING_PATHS.contains(path)) return true;
    response.sendError(HttpServletResponse.SC_FORBIDDEN,
        "Blocked by policy mode READ_ONLY: the platform is running read-only. "
            + "State-changing requests are refused while this mode is active.");
    return false;
  }
}
