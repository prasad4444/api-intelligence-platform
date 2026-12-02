package com.apiintel.security;

import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.notify.OutlookGraphMailService;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * PIN service tests on file-backed SQLite migrated through V6. The mail
 * service is unconfigured (blank credentials), so no HTTP is attempted —
 * that path is covered by OutlookGraphMailServiceTest with WireMock.
 */
class PasswordResetServiceTest {

  private JdbcTemplate db;
  private PlatformUserService users;
  private PasswordEncoder encoder;
  private FixedPinService resets;

  /** Service with a predictable PIN, so tests can present the right one. */
  static class FixedPinService extends PasswordResetService {
    String nextPin = "123456";

    FixedPinService(JdbcTemplate db, PasswordEncoder encoder, PlatformUserService users,
        OutlookGraphMailService mail) {
      super(db, encoder, users, mail);
    }

    @Override
    protected String generatePin() {
      return nextPin;
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    var file = Files.createTempDirectory("pin-reset-test").resolve("platform.sqlite");
    String url = "jdbc:sqlite:" + file;
    Flyway.configure().dataSource(url, "", "").locations("classpath:db/sqlite").load().migrate();
    db = new JdbcTemplate(new DriverManagerDataSource(url, "", ""));
    encoder = new BCryptPasswordEncoder();
    users = new PlatformUserService(db, encoder);
    // Blank Outlook credentials: sendPinEmail returns false, no network.
    resets = new FixedPinService(db, encoder, users,
        new OutlookGraphMailService("", "", "", null));
    users.create("alice", "old-password-1", "Alice", List.of("DEVELOPER"), true,
        "alice@example.com");
    users.create("bob", "old-password-2", "Bob", List.of("DEVELOPER"), true, null);
  }

  private int pinCount(String userId) {
    return db.queryForObject("SELECT COUNT(*) FROM password_reset_pins WHERE user_id=?",
        Integer.class, userId);
  }

  private String userId(String username) {
    return String.valueOf(users.findByUsername(username).orElseThrow().get("id"));
  }

  private String storedPasswordHash(String username) {
    return db.queryForObject("SELECT password_hash FROM platform_users WHERE username=?",
        String.class, username);
  }

  @Test
  void unknownIdentifierReturnsGenericAndCreatesNoPin() {
    assertEquals(PasswordResetService.GENERIC_FORGOT_MESSAGE,
        resets.requestReset("nobody", "127.0.0.1"));
    assertEquals(0, pinCount("nobody"));
  }

  @Test
  void userWithoutEmailReturnsGenericAndCreatesNoPin() {
    assertEquals(PasswordResetService.GENERIC_FORGOT_MESSAGE,
        resets.requestReset("bob", "127.0.0.1"));
    assertEquals(0, pinCount(userId("bob")));
  }

  @Test
  void happyPathByUsernameAndByEmail() {
    // By username…
    assertEquals(PasswordResetService.GENERIC_FORGOT_MESSAGE,
        resets.requestReset("alice", "127.0.0.1"));
    assertEquals(1, pinCount(userId("alice")));
    resets.resetPassword("alice", "123456", "new-password-1", "127.0.0.1");
    assertTrue(encoder.matches("new-password-1", storedPasswordHash("alice")));
    assertNotNull(users.passwordUpdatedAt("alice"));
    // …and the consumed PIN cannot be reused.
    assertThrows(IllegalArgumentException.class,
        () -> resets.resetPassword("alice", "123456", "new-password-2", "127.0.0.1"));

    // By email, with a fresh PIN.
    resets.nextPin = "654321";
    resets.requestReset("alice@example.com", "127.0.0.1");
    resets.resetPassword("ALICE@EXAMPLE.COM", "654321", "new-password-3", "127.0.0.1");
    assertTrue(encoder.matches("new-password-3", storedPasswordHash("alice")));
  }

  @Test
  void wrongPinFiveTimesInvalidatesPin() {
    resets.requestReset("alice", "127.0.0.1");
    for (int i = 0; i < 5; i++) {
      assertThrows(IllegalArgumentException.class,
          () -> resets.resetPassword("alice", "000000", "new-password-1", "127.0.0.1"));
    }
    // Even the right PIN is dead after 5 wrong attempts.
    assertThrows(IllegalArgumentException.class,
        () -> resets.resetPassword("alice", "123456", "new-password-1", "127.0.0.1"));
    assertTrue(encoder.matches("old-password-1", storedPasswordHash("alice")));
  }

  @Test
  void expiredPinIsRejectedAndConsumed() {
    String id = userId("alice");
    db.update("INSERT INTO password_reset_pins(id,user_id,pin_hash,expires_at,attempts,used,created_at) VALUES(?,?,?,?,0,0,?)",
        UUID.randomUUID().toString(), id, encoder.encode("123456"),
        Instant.now().minusSeconds(60).toString(), Instant.now().minusSeconds(660).toString());
    assertThrows(IllegalArgumentException.class,
        () -> resets.resetPassword("alice", "123456", "new-password-1", "127.0.0.1"));
    assertEquals(1, db.queryForObject(
        "SELECT used FROM password_reset_pins WHERE user_id=?", Integer.class, id));
  }

  @Test
  void newRequestInvalidatesOldPin() {
    resets.requestReset("alice", "127.0.0.1");
    resets.nextPin = "222222";
    // Cooldown is 60s, so a second immediate request keeps the first PIN;
    // expire it directly, then the new request must replace it.
    db.update("UPDATE password_reset_pins SET created_at=? WHERE user_id=?",
        Instant.now().minusSeconds(120).toString(), userId("alice"));
    resets.requestReset("alice", "127.0.0.1");
    assertEquals(2, pinCount(userId("alice")));
    assertThrows(IllegalArgumentException.class,
        () -> resets.resetPassword("alice", "123456", "new-password-1", "127.0.0.1"));
    resets.resetPassword("alice", "222222", "new-password-1", "127.0.0.1");
    assertTrue(encoder.matches("new-password-1", storedPasswordHash("alice")));
  }

  @Test
  void resendWithinCooldownKeepsSinglePin() {
    resets.requestReset("alice", "127.0.0.1");
    resets.requestReset("alice", "127.0.0.1");
    assertEquals(1, pinCount(userId("alice")));
  }

  @Test
  void shortPasswordIsRejected() {
    resets.requestReset("alice", "127.0.0.1");
    assertThrows(IllegalArgumentException.class,
        () -> resets.resetPassword("alice", "123456", "short", "127.0.0.1"));
    assertTrue(encoder.matches("old-password-1", storedPasswordHash("alice")));
  }
}
