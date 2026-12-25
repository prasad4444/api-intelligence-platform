package com.apiintel.platform.security;
import com.apiintel.platform.security.PlatformAccess.*;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
/** Server-side permission enforcement for platform endpoints. Roles come from granted authorities
 * (ROLE_DEVELOPER etc. or bare role names); unknown authorities grant nothing. Authenticated users
 * with no mapped role get VIEWER (read-only) — never write access by default. */
@Component
public class PermissionGuard {
  public Set<Role> roles(Authentication auth){
    Set<Role> out = EnumSet.noneOf(Role.class);
    if (auth != null && auth.isAuthenticated()) {
      auth.getAuthorities().forEach(a -> {
        String n = a.getAuthority().replaceFirst("^ROLE_","");
        try { out.add(Role.valueOf(n)); } catch (IllegalArgumentException ignored) {
          if (n.equals("TESTER")) out.add(Role.QA_ENGINEER);
          else if (n.equals("REVIEWER")) out.add(Role.ENGINEERING_LEAD);
        }
      });
      if (out.isEmpty()) out.add(Role.VIEWER);
    }
    return out;
  }
  public void require(Authentication auth, Permission p){
    if (!PlatformAccess.allowed(roles(auth), p))
      throw new AccessDeniedException("missing permission: " + p);
  }
}
