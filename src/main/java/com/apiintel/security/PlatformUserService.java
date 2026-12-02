package com.apiintel.security;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlatformUserService implements UserDetailsService {

  private final JdbcTemplate db;
  private final PasswordEncoder encoder;

  public PlatformUserService(JdbcTemplate db, PasswordEncoder encoder) {
    this.db = db;
    this.encoder = encoder;
  }

  @Transactional
  public void bootstrap(String admin, String developer, String reviewer) {
    if (admin == null || admin.isBlank()) {
      throw new IllegalStateException("Set ADMIN_PASSWORD before starting the platform");
    }
    ensure("admin", admin, "Administrator", List.of("ADMIN", "REVIEWER", "DEVELOPER", "TESTER"));
    if (developer != null && !developer.isBlank()) {
      ensure("developer", developer, "Developer", List.of("DEVELOPER", "TESTER"));
    }
    if (reviewer != null && !reviewer.isBlank()) {
      ensure("reviewer", reviewer, "Reviewer", List.of("REVIEWER"));
    }
  }

  private void ensure(String username, String password, String display, List<String> roles) {
    var existing = findByUsername(username);
    if (existing.isPresent()) {
      var row = existing.get();
      // Deliberate: boot-time re-hash of the same env password does NOT bump
      // password_updated_at, so restarts don't revoke everyone's sessions.
      db.update(
        "UPDATE platform_users SET password_hash=?, display_name=?, roles=?, enabled=1, updated_at=? WHERE id=?",
        encoder.encode(password),
        display,
        String.join(",", roles),
        Instant.now().toString(),
        row.get("id")
      );
      return;
    }
    create(username, password, display, roles, true);
  }

  public Map<String, Object> create(
    String username,
    String password,
    String displayName,
    List<String> roles,
    boolean enabled
  ) {
    return create(username, password, displayName, roles, enabled, null);
  }

  public Map<String, Object> create(
    String username,
    String password,
    String displayName,
    List<String> roles,
    boolean enabled,
    String email
  ) {
    if (username == null || !username.matches("[a-zA-Z0-9._-]{2,60}")) {
      throw new IllegalArgumentException("Username must be 2–60 letters, digits, dots, underscores or hyphens");
    }
    if (password == null || password.length() < 10) {
      throw new IllegalArgumentException("Password must be at least 10 characters");
    }
    if (roles == null || roles.isEmpty()) {
      throw new IllegalArgumentException("Assign at least one role");
    }
    for (String role : roles) {
      if (!Set.of("ADMIN", "REVIEWER", "DEVELOPER", "TESTER").contains(role)) {
        throw new IllegalArgumentException("Unsupported role: " + role);
      }
    }
    if (findByUsername(username).isPresent()) {
      throw new IllegalArgumentException("Username already exists");
    }
    String cleanEmail = validateEmail(email, null);
    String id = UUID.randomUUID().toString();
    Instant now = Instant.now();
    db.update(
      "INSERT INTO platform_users(id,username,password_hash,display_name,roles,enabled,email,password_updated_at,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
      id,
      username,
      encoder.encode(password),
      displayName == null ? username : displayName,
      String.join(",", roles),
      enabled ? 1 : 0,
      cleanEmail,
      now.toString(),
      now.toString(),
      now.toString()
    );
    return publicView(require(id));
  }

  public Map<String, Object> update(
    String id,
    String displayName,
    List<String> roles,
    Boolean enabled,
    String password
  ) {
    return update(id, displayName, roles, enabled, password, null);
  }

  /**
   * Admin update. {@code email == null} leaves the email untouched;
   * a blank email clears it. A password change stamps password_updated_at,
   * which revokes sessions issued before the change (see
   * PasswordChangeSessionFilter).
   */
  public Map<String, Object> update(
    String id,
    String displayName,
    List<String> roles,
    Boolean enabled,
    String password,
    String email
  ) {
    var row = require(id);
    if (displayName != null) row.put("display_name", displayName);
    if (roles != null && !roles.isEmpty()) {
      for (String role : roles) {
        if (!Set.of("ADMIN", "REVIEWER", "DEVELOPER", "TESTER").contains(role)) {
          throw new IllegalArgumentException("Unsupported role: " + role);
        }
      }
      row.put("roles", String.join(",", roles));
    }
    if (enabled != null) row.put("enabled", enabled ? 1 : 0);
    if (email != null) row.put("email", validateEmail(email, id));
    String hash = (String) row.get("password_hash");
    boolean passwordChanged = false;
    if (password != null && !password.isBlank()) {
      if (password.length() < 10) throw new IllegalArgumentException("Password must be at least 10 characters");
      hash = encoder.encode(password);
      passwordChanged = true;
    }
    String now = Instant.now().toString();
    db.update(
      "UPDATE platform_users SET display_name=?, roles=?, enabled=?, password_hash=?, email=?, password_updated_at=?, updated_at=? WHERE id=?",
      row.get("display_name"),
      row.get("roles"),
      row.get("enabled"),
      hash,
      row.get("email"),
      passwordChanged ? now : row.get("password_updated_at"),
      now,
      id
    );
    return publicView(require(id));
  }

  /**
   * Sets a user's password (used by the PIN reset). Always stamps
   * password_updated_at so pre-reset sessions are revoked.
   */
  public void setPassword(String id, String newPassword) {
    require(id);
    if (newPassword == null || newPassword.length() < 10) {
      throw new IllegalArgumentException("Password must be at least 10 characters");
    }
    String now = Instant.now().toString();
    db.update(
      "UPDATE platform_users SET password_hash=?, password_updated_at=?, updated_at=? WHERE id=?",
      encoder.encode(newPassword), now, now, id
    );
  }

  public List<Map<String, Object>> list() {
    return db
      .queryForList(
        "SELECT id,username,display_name,roles,enabled,email,created_at,updated_at FROM platform_users ORDER BY username"
      )
      .stream()
      .map(this::normalize)
      .toList();
  }

  public Optional<Map<String, Object>> findByUsername(String username) {
    var rows = db.queryForList("SELECT * FROM platform_users WHERE username=?", username);
    return rows.stream().findFirst().map(this::normalize);
  }

  public Optional<Map<String, Object>> findByEmail(String email) {
    if (email == null || email.isBlank()) return Optional.empty();
    var rows = db.queryForList(
        "SELECT * FROM platform_users WHERE email IS NOT NULL AND LOWER(email)=LOWER(?)",
        email.trim());
    return rows.stream().findFirst().map(this::normalize);
  }

  /**
   * Forgot/reset lookup: an identifier containing '@' is an email, anything
   * else a username. Usernames cannot contain '@' (see create()).
   */
  public Optional<Map<String, Object>> findByUsernameOrEmail(String identifier) {
    if (identifier == null || identifier.isBlank()) return Optional.empty();
    String clean = identifier.trim();
    return clean.contains("@") ? findByEmail(clean) : findByUsername(clean);
  }

  /**
   * When the user's password last changed via an explicit set (admin update
   * or PIN reset). Null when never changed that way — e.g. bootstrap users,
   * whose boot-time re-hash deliberately does not bump the stamp.
   */
  public Instant passwordUpdatedAt(String username) {
    var rows = db.queryForList(
        "SELECT password_updated_at FROM platform_users WHERE username=?", username);
    if (rows.isEmpty()) return null;
    Object value = rows.get(0).get("password_updated_at");
    if (value == null) {
      // SQLite/H2 may return the column upper-cased.
      value = rows.get(0).get("PASSWORD_UPDATED_AT");
    }
    if (value == null || String.valueOf(value).isBlank()) return null;
    try {
      return Instant.parse(String.valueOf(value));
    } catch (Exception e) {
      return null;
    }
  }

  /**
   * Validates an email for create/update. Blank clears it (null). Returns the
   * trimmed value or null. Rejects malformed addresses and addresses already
   * held by another user (case-insensitive); {@code selfId} exempts that user.
   */
  String validateEmail(String email, String selfId) {
    if (email == null || email.isBlank()) return null;
    String clean = email.trim();
    if (clean.length() > 200 || !clean.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
      throw new IllegalArgumentException("Enter a valid email address");
    }
    var clash = findByEmail(clean);
    if (clash.isPresent() && !String.valueOf(clash.get().get("id")).equals(selfId)) {
      throw new IllegalArgumentException("Email is already used by another user");
    }
    return clean;
  }

  public Map<String, Object> require(String id) {
    var rows = db.queryForList("SELECT * FROM platform_users WHERE id=?", id);
    if (rows.isEmpty()) throw new IllegalArgumentException("User not found");
    return normalize(rows.get(0));
  }

  public Map<String, Object> requireUsername(String username) {
    return findByUsername(username).orElseThrow(() -> new IllegalArgumentException("User not found"));
  }

  public Map<String, Object> publicView(Map<String, Object> row) {
    var view = new LinkedHashMap<String, Object>();
    view.put("id", row.get("id"));
    view.put("username", row.get("username"));
    view.put("displayName", row.get("display_name"));
    view.put("roles", Arrays.asList(String.valueOf(row.get("roles")).split(",")));
    view.put("enabled", toBool(row.get("enabled")));
    view.put("email", row.get("email"));
    view.put("createdAt", row.get("created_at"));
    view.put("updatedAt", row.get("updated_at"));
    return view;
  }

  @Override
  public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
    var row = findByUsername(username).orElseThrow(() -> new UsernameNotFoundException(username));
    if (!toBool(row.get("enabled"))) throw new UsernameNotFoundException(username);
    var authorities = Arrays.stream(String.valueOf(row.get("roles")).split(","))
      .filter(r -> !r.isBlank())
      .map(r -> new SimpleGrantedAuthority("ROLE_" + r.trim()))
      .collect(Collectors.toList());
    return User.withUsername(String.valueOf(row.get("username")))
      .password(String.valueOf(row.get("password_hash")))
      .authorities(authorities)
      .build();
  }

  private Map<String, Object> normalize(Map<String, Object> row) {
    var copy = new LinkedHashMap<>(row);
    if (copy.containsKey("DISPLAY_NAME")) copy.putIfAbsent("display_name", copy.get("DISPLAY_NAME"));
    if (copy.containsKey("PASSWORD_HASH")) copy.putIfAbsent("password_hash", copy.get("PASSWORD_HASH"));
    if (copy.containsKey("CREATED_AT")) copy.putIfAbsent("created_at", copy.get("CREATED_AT"));
    if (copy.containsKey("UPDATED_AT")) copy.putIfAbsent("updated_at", copy.get("UPDATED_AT"));
    if (copy.containsKey("USERNAME")) copy.putIfAbsent("username", copy.get("USERNAME"));
    if (copy.containsKey("ROLES")) copy.putIfAbsent("roles", copy.get("ROLES"));
    if (copy.containsKey("ENABLED")) copy.putIfAbsent("enabled", copy.get("ENABLED"));
    if (copy.containsKey("ID")) copy.putIfAbsent("id", copy.get("ID"));
    if (copy.containsKey("EMAIL")) copy.putIfAbsent("email", copy.get("EMAIL"));
    if (copy.containsKey("PASSWORD_UPDATED_AT")) copy.putIfAbsent("password_updated_at", copy.get("PASSWORD_UPDATED_AT"));
    return copy;
  }

  private boolean toBool(Object value) {
    if (value instanceof Boolean b) return b;
    if (value instanceof Number n) return n.intValue() != 0;
    return "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value));
  }
}
