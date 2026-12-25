package com.apiintel.platform.admin;
import com.apiintel.platform.audit.AuditLog;
import com.apiintel.platform.security.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
/**
 * Multi-user administration API (section 10): workspace access grants mapping users to granular
 * RBAC roles, persisted in SQLite (V9). This complements existing login/auth — it does not replace
 * user accounts or passwords, and never returns credentials. All endpoints require ADMIN_USERS.
 */
@RestController @RequestMapping("/api/platform/admin")
public class PlatformAdminController {
  public record GrantBody(String userId, String workspaceId, String role) {}
  public record Grant(String id, String userId, String workspaceId, String role, String grantedBy, String createdAt) {}
  private final JdbcTemplate jdbc; private final PermissionGuard guard; private final AuditLog audit;
  public PlatformAdminController(JdbcTemplate j, PermissionGuard g, AuditLog a){ jdbc=j; guard=g; audit=a; }

  @GetMapping("/grants")
  public List<Grant> grants(Authentication auth){
    guard.require(auth, PlatformAccess.Permission.ADMIN_USERS);
    return jdbc.query("SELECT id,user_id,workspace_id,role,granted_by,created_at FROM platform_access_grants ORDER BY created_at",
      (rs,i)->new Grant(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6)));
  }
  @PostMapping("/grants")
  public Grant grant(@RequestBody GrantBody b, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.ADMIN_USERS);
    if (b.userId()==null||b.userId().isBlank()) throw new IllegalArgumentException("userId required");
    PlatformAccess.Role role = PlatformAccess.Role.valueOf(b.role()); // validates role name
    String ws = b.workspaceId()==null||b.workspaceId().isBlank() ? "default" : b.workspaceId();
    Grant g = new Grant(UUID.randomUUID().toString(), b.userId(), ws, role.name(), auth.getName(), Instant.now().toString());
    jdbc.update("INSERT INTO platform_access_grants(id,user_id,workspace_id,role,granted_by,created_at) VALUES(?,?,?,?,?,?)",
      g.id(),g.userId(),g.workspaceId(),g.role(),g.grantedBy(),g.createdAt());
    audit.record(auth.getName(),"admin.grant",g.userId()+":"+g.role(),"GRANTED");
    return g;
  }
  @DeleteMapping("/grants/{id}")
  public Map<String,Object> revoke(@PathVariable String id, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.ADMIN_USERS);
    int n = jdbc.update("DELETE FROM platform_access_grants WHERE id=?", id);
    audit.record(auth.getName(),"admin.revoke",id,n>0?"REVOKED":"NOT_FOUND");
    return Map.of("revoked",n>0);
  }
  @GetMapping("/roles")
  public Map<String,Set<PlatformAccess.Permission>> roles(Authentication auth){
    guard.require(auth, PlatformAccess.Permission.ADMIN_USERS);
    Map<String,Set<PlatformAccess.Permission>> out = new TreeMap<>();
    for (PlatformAccess.Role r: PlatformAccess.Role.values()) out.put(r.name(), r.permissions());
    return out;
  }
}
