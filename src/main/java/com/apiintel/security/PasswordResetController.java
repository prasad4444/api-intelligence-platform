package com.apiintel.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public password-reset endpoints (permitAll in SecurityConfig; CSRF still
 * applies — the frontend fetches /api/csrf first, as it does for login).
 *
 * <p>Forgot-password ALWAYS answers 200 with the same generic message,
 * whether the account exists or not, so it cannot be used to enumerate
 * accounts. Reset answers 400 with a generic "Invalid or expired PIN."
 * for any PIN failure, again without distinguishing the cause.
 */
@RestController
@RequestMapping("/api/auth")
public class PasswordResetController {

  private final PasswordResetService resets;

  public PasswordResetController(PasswordResetService resets) {
    this.resets = resets;
  }

  @PostMapping("/forgot-password")
  public Map<String, String> forgot(
      @RequestBody Map<String, Object> body, HttpServletRequest req) {
    String identifier = field(body, "identifier", "username", "email");
    return Map.of("message", resets.requestReset(identifier, req.getRemoteAddr()));
  }

  @PostMapping("/reset-password")
  public Map<String, String> reset(
      @RequestBody Map<String, Object> body, HttpServletRequest req) {
    String identifier = field(body, "identifier", "username", "email");
    String pin = field(body, "pin");
    String newPassword = field(body, "newPassword", "password");
    resets.resetPassword(identifier, pin, newPassword, req.getRemoteAddr());
    return Map.of("message", "Password updated. Sign in with your new password.");
  }

  private static String field(Map<String, Object> body, String... keys) {
    if (body == null) return "";
    for (String key : keys) {
      Object value = body.get(key);
      if (value != null && !String.valueOf(value).isBlank()) return String.valueOf(value);
    }
    return "";
  }
}
