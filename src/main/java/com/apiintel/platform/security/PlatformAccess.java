package com.apiintel.platform.security;
import java.util.*;
/** Granular permissions; roles are bundles only. Backend must check permission, not UI visibility. */
public final class PlatformAccess {
  private PlatformAccess(){}
  public enum Permission { WORKSPACE_READ,WORKSPACE_WRITE,CONNECTOR_READ,CONNECTOR_MANAGE,CONNECTOR_EXECUTE,
    PIPELINE_READ,PIPELINE_EXECUTE,PIPELINE_APPROVE,TEST_GENERATE,TEST_EXECUTE,REPO_COMMIT,ADMIN_USERS,ADMIN_VAULT,AUDIT_READ }
  public enum Role {
    SUPER_ADMIN(EnumSet.allOf(Permission.class)),
    ADMIN(EnumSet.of(Permission.WORKSPACE_READ,Permission.WORKSPACE_WRITE,Permission.CONNECTOR_READ,Permission.CONNECTOR_MANAGE,
      Permission.CONNECTOR_EXECUTE,Permission.PIPELINE_READ,Permission.PIPELINE_EXECUTE,Permission.PIPELINE_APPROVE,
      Permission.TEST_GENERATE,Permission.TEST_EXECUTE,Permission.ADMIN_USERS,Permission.AUDIT_READ)),
    ENGINEERING_LEAD(EnumSet.of(Permission.WORKSPACE_READ,Permission.WORKSPACE_WRITE,Permission.CONNECTOR_READ,Permission.CONNECTOR_EXECUTE,
      Permission.PIPELINE_READ,Permission.PIPELINE_EXECUTE,Permission.PIPELINE_APPROVE,Permission.TEST_GENERATE,Permission.TEST_EXECUTE,Permission.REPO_COMMIT)),
    DEVELOPER(EnumSet.of(Permission.WORKSPACE_READ,Permission.WORKSPACE_WRITE,Permission.CONNECTOR_READ,Permission.CONNECTOR_EXECUTE,
      Permission.PIPELINE_READ,Permission.PIPELINE_EXECUTE,Permission.TEST_GENERATE,Permission.TEST_EXECUTE)),
    QA_ENGINEER(EnumSet.of(Permission.WORKSPACE_READ,Permission.CONNECTOR_READ,Permission.PIPELINE_READ,Permission.PIPELINE_EXECUTE,
      Permission.TEST_GENERATE,Permission.TEST_EXECUTE)),
    VIEWER(EnumSet.of(Permission.WORKSPACE_READ,Permission.CONNECTOR_READ,Permission.PIPELINE_READ));
    private final Set<Permission> permissions;
    Role(Set<Permission> p){ permissions=Collections.unmodifiableSet(p); }
    public boolean allows(Permission p){ return permissions.contains(p); }
    public Set<Permission> permissions(){ return permissions; }
  }
  public static boolean allowed(Collection<Role> roles,Permission p){
    return roles!=null && roles.stream().anyMatch(r->r.allows(p));
  }
}
