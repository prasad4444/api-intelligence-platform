package com.apiintel.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lazy session revocation after a password change.
 *
 * <p>The platform keeps plain servlet sessions (no Spring Session, no
 * SessionRegistry), so there is no server-side list of sessions to destroy at
 * reset time. Instead, every password change stamps
 * {@code platform_users.password_updated_at}, and this filter — registered
 * inside the Spring Security chain, after the authentication filter — rejects
 * any authenticated request whose session was created BEFORE that stamp
 * (401, session invalidated). Effect: a pre-reset session, including a stolen
 * one, works at most until its next request, at which point it is dead.
 *
 * <p>Known gap (see also the job report): revocation is enforced on the next
 * request, not eagerly at reset time, and sessions cannot be enumerated or
 * force-destroyed without a session store. Boot-time re-hashing of the env
 * passwords in {@code PlatformUserService.bootstrap} deliberately does NOT
 * bump the stamp (the password value is unchanged), so restarts do not log
 * everyone out.
 */
public class PasswordChangeSessionFilter extends OncePerRequestFilter {

  private static final Logger log = LoggerFactory.getLogger(PasswordChangeSessionFilter.class);

  private final PlatformUserService users;

  public PasswordChangeSessionFilter(PlatformUserService users) {
    this.users = users;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain chain) throws ServletException, IOException {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    HttpSession session = request.getSession(false);
    if (auth != null && auth.isAuthenticated()
        && !(auth instanceof AnonymousAuthenticationToken)
        && session != null) {
      try {
        Instant changed = users.passwordUpdatedAt(auth.getName());
        if (changed != null
            && Instant.ofEpochMilli(session.getCreationTime()).isBefore(changed)) {
          session.invalidate();
          SecurityContextHolder.clearContext();
          response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
          return;
        }
      } catch (Exception e) {
        // The users table is the same one authentication just read, so this
        // should not happen; fail open (and loudly) rather than 500ing the
        // whole platform on a filter lookup failure.
        log.warn("Password-change session check failed for {}: {}",
            auth.getName(), e.getMessage());
      }
    }
    chain.doFilter(request, response);
  }
}
