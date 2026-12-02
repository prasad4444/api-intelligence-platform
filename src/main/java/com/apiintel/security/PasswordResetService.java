package com.apiintel.security;

import com.apiintel.notify.OutlookGraphMailService;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/**
 * PIN-based password reset.
 *
 * <p>Flow: {@code POST /api/auth/forgot-password} with a username or email
 * issues a 6-digit PIN (SecureRandom) that is stored ONLY as a BCrypt hash in
 * {@code password_reset_pins}, valid 10 minutes, 5 attempts, single use; a new
 * request invalidates any earlier PIN. The PIN is mailed via the owner's
 * personal Outlook over Microsoft Graph. The endpoint ALWAYS returns the same
 * generic message — it never reveals whether the account exists, has an
 * email, or whether mail was actually sent. {@code POST
 * /api/auth/reset-password} verifies the PIN and sets the new password
 * (min 10 chars, the existing rule); a successful reset stamps
 * {@code platform_users.password_updated_at}, which the session filter uses
 * to revoke sessions issued before the reset.
 *
 * <p>Rate limits are in-memory, per identifier and per remote IP, with no new
 * dependencies. They reset when the single-JAR process restarts, which is
 * acceptable for this deployment: the per-PIN 5-attempt cap and 10-minute
 * expiry in the database are the durable guards.
 */
@Service
public class PasswordResetService {

  private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

  public static final int PIN_TTL_MINUTES = 10;
  public static final int MAX_PIN_ATTEMPTS = 5;
  public static final long RESEND_COOLDOWN_SECONDS = 60;
  public static final int MIN_PASSWORD_LENGTH = 10;
  public static final String GENERIC_FORGOT_MESSAGE =
      "If an account exists for that username or email, a reset PIN has been sent. "
          + "It expires in 10 minutes.";
  private static final int FORGOT_PER_IDENTIFIER_PER_HOUR = 5;
  private static final int FORGOT_PER_IP_PER_HOUR = 20;
  private static final int RESET_PER_IDENTIFIER_PER_HOUR = 10;
  private static final int RESET_PER_IP_PER_HOUR = 30;

  private final JdbcTemplate db;
  private final PasswordEncoder encoder;
  private final PlatformUserService users;
  private final OutlookGraphMailService mail;
  private final SecureRandom random = new SecureRandom();
  private final RateLimiter limiter = new RateLimiter();

  public PasswordResetService(JdbcTemplate db, PasswordEncoder encoder,
      PlatformUserService users, OutlookGraphMailService mail) {
    this.db = db;
    this.encoder = encoder;
    this.users = users;
    this.mail = mail;
  }

  /**
   * Issues a PIN when the identifier resolves to an enabled user with an
   * email. Always returns the same generic message, including for unknown
   * identifiers, users without an email, mail failures, and Graph not being
   * configured — callers must not distinguish those cases.
   */
  @Transactional
  public String requestReset(String identifier, String remoteIp) {
    String id = identifier == null ? "" : identifier.trim();
    if (id.isEmpty()) return GENERIC_FORGOT_MESSAGE;
    enforceLimit("forgot:id:" + id.toLowerCase(), FORGOT_PER_IDENTIFIER_PER_HOUR);
    enforceLimit("forgot:ip:" + ipKey(remoteIp), FORGOT_PER_IP_PER_HOUR);
    var user = users.findByUsernameOrEmail(id);
    if (user.isEmpty()) return GENERIC_FORGOT_MESSAGE;
    var row = user.get();
    if (!toBool(row.get("enabled"))) return GENERIC_FORGOT_MESSAGE;
    String email = row.get("email") == null ? "" : String.valueOf(row.get("email")).trim();
    if (email.isEmpty()) {
      // No address on file: nothing to send to. Stay generic; an admin can
      // set the user's email (PUT /api/users/{id}) and they can retry.
      log.warn("Password reset requested for user without an email on file");
      return GENERIC_FORGOT_MESSAGE;
    }
    String userId = String.valueOf(row.get("id"));
    if (recentPinExists(userId)) {
      // Inside the 60s resend cooldown: keep the live PIN, send nothing.
      return GENERIC_FORGOT_MESSAGE;
    }
    // A new request invalidates any earlier PIN for this user.
    db.update("UPDATE password_reset_pins SET used=1 WHERE user_id=? AND used=0", userId);
    String pin = generatePin();
    Instant now = Instant.now();
    db.update(
        "INSERT INTO password_reset_pins(id,user_id,pin_hash,expires_at,attempts,used,created_at)"
            + " VALUES(?,?,?,?,0,0,?)",
        UUID.randomUUID().toString(), userId, encoder.encode(pin),
        now.plus(Duration.ofMinutes(PIN_TTL_MINUTES)).toString(), now.toString());
    if (!mail.sendPinEmail(email, pin, PIN_TTL_MINUTES)) {
      // Graph unconfigured or send failed: the PIN row stays (an admin can
      // fix mail and the user retries), but the caller hears nothing.
      log.warn("Password reset PIN could not be mailed (Graph unconfigured or send failed)");
    }
    return GENERIC_FORGOT_MESSAGE;
  }

  /**
   * Verifies the PIN and sets the new password. Throws IllegalArgumentException
   * with a generic message for a wrong/expired/consumed PIN so the caller
   * cannot tell which, and for a too-short password.
   */
  @Transactional
  public void resetPassword(String identifier, String pin, String newPassword, String remoteIp) {
    if (newPassword == null || newPassword.length() < MIN_PASSWORD_LENGTH) {
      throw new IllegalArgumentException(
          "New password must be at least " + MIN_PASSWORD_LENGTH + " characters");
    }
    String id = identifier == null ? "" : identifier.trim();
    String suppliedPin = pin == null ? "" : pin.trim();
    if (id.isEmpty() || suppliedPin.isEmpty()) {
      throw new IllegalArgumentException("Invalid or expired PIN.");
    }
    enforceLimit("reset:id:" + id.toLowerCase(), RESET_PER_IDENTIFIER_PER_HOUR);
    enforceLimit("reset:ip:" + ipKey(remoteIp), RESET_PER_IP_PER_HOUR);
    var user = users.findByUsernameOrEmail(id);
    if (user.isEmpty()) throw new IllegalArgumentException("Invalid or expired PIN.");
    // A PIN issued before the account was disabled must not stay usable.
    if (!toBool(user.get().get("enabled"))) {
      throw new IllegalArgumentException("Invalid or expired PIN.");
    }
    String userId = String.valueOf(user.get().get("id"));
    Map<String, Object> pinRow = latestLivePin(userId);
    if (pinRow == null) throw new IllegalArgumentException("Invalid or expired PIN.");
    Instant now = Instant.now();
    Instant expires = parseInstant(pinRow.get("expires_at"));
    if (expires == null || !expires.isAfter(now)) {
      consumePin(pinRow);
      throw new IllegalArgumentException("Invalid or expired PIN.");
    }
    int attempts = toInt(pinRow.get("attempts"));
    if (attempts >= MAX_PIN_ATTEMPTS) {
      consumePin(pinRow);
      throw new IllegalArgumentException("Invalid or expired PIN.");
    }
    String hash = String.valueOf(pinRow.get("pin_hash"));
    if (!encoder.matches(suppliedPin, hash)) {
      int next = attempts + 1;
      db.update("UPDATE password_reset_pins SET attempts=?, used=? WHERE id=?",
          next, next >= MAX_PIN_ATTEMPTS ? 1 : 0, pinRow.get("id"));
      throw new IllegalArgumentException("Invalid or expired PIN.");
    }
    consumePin(pinRow);
    // setPassword stamps password_updated_at, revoking pre-reset sessions.
    users.setPassword(userId, newPassword);
  }

  /** 6-digit PIN, "000000"–"999999" via SecureRandom. Overridable for tests. */
  protected String generatePin() {
    return String.format("%06d", random.nextInt(1_000_000));
  }

  private boolean recentPinExists(String userId) {
    Instant cutoff = Instant.now().minusSeconds(RESEND_COOLDOWN_SECONDS);
    Integer count = db.queryForObject(
        "SELECT COUNT(*) FROM password_reset_pins"
            + " WHERE user_id=? AND used=0 AND created_at>=?",
        Integer.class, userId, cutoff.toString());
    return count != null && count > 0;
  }

  private Map<String, Object> latestLivePin(String userId) {
    var rows = db.queryForList(
        "SELECT * FROM password_reset_pins WHERE user_id=? AND used=0"
            + " ORDER BY created_at DESC LIMIT 1",
        userId);
    return rows.isEmpty() ? null : rows.get(0);
  }

  private void consumePin(Map<String, Object> pinRow) {
    db.update("UPDATE password_reset_pins SET used=1 WHERE id=?", pinRow.get("id"));
  }

  private void enforceLimit(String key, int maxPerHour) {
    if (!limiter.allow(key, maxPerHour)) {
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
          "Too many reset attempts. Try again later.");
    }
  }

  private static String ipKey(String remoteIp) {
    return remoteIp == null || remoteIp.isBlank() ? "unknown" : remoteIp.trim();
  }

  private static Instant parseInstant(Object value) {
    if (value == null) return null;
    try {
      return Instant.parse(String.valueOf(value));
    } catch (Exception e) {
      return null;
    }
  }

  static boolean toBool(Object value) {
    if (value instanceof Boolean b) return b;
    if (value instanceof Number n) return n.intValue() != 0;
    return "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value));
  }

  private static int toInt(Object value) {
    if (value instanceof Number n) return n.intValue();
    try {
      return Integer.parseInt(String.valueOf(value));
    } catch (Exception e) {
      return 0;
    }
  }

  /** Tiny in-memory sliding-window limiter (1h window, per key). No new deps. */
  static class RateLimiter {
    private final ConcurrentHashMap<String, ArrayDeque<Instant>> attempts =
        new ConcurrentHashMap<>();

    synchronized boolean allow(String key, int maxPerHour) {
      Instant cutoff = Instant.now().minus(Duration.ofHours(1));
      ArrayDeque<Instant> queue = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
      while (!queue.isEmpty() && !queue.peekFirst().isAfter(cutoff)) queue.removeFirst();
      if (queue.size() >= maxPerHour) return false;
      queue.addLast(Instant.now());
      return true;
    }
  }
}
