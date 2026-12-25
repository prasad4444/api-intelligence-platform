package com.apiintel.platform.observability;
import com.apiintel.platform.audit.AuditLog;
import com.apiintel.platform.connectors.ConnectorRegistry;
import com.apiintel.platform.marketplace.ConnectorCatalog;
import com.apiintel.platform.pipeline.PipelineEngine;
import com.apiintel.platform.security.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
/** System health + marketplace + audit read endpoints (sections 6/17). No secrets exposed. */
@RestController @RequestMapping("/api/platform")
public class PlatformHealthController {
  private final ConnectorRegistry registry; private final ConnectorCatalog catalog;
  private final PipelineEngine pipelines; private final AuditLog audit; private final PermissionGuard guard;
  public PlatformHealthController(ConnectorRegistry r, ConnectorCatalog c, PipelineEngine p, AuditLog a, PermissionGuard g){
    registry=r; catalog=c; pipelines=p; audit=a; guard=g; }
  @GetMapping("/health")
  public Map<String,Object> health(Authentication auth){
    guard.require(auth, PlatformAccess.Permission.WORKSPACE_READ);
    return Map.of("status","UP","registeredConnectors",registry.catalog().size(),
        "pipelineExecutions",pipelines.history().size(),
        "note","connector live health requires per-user credentials via /connectors/{id}/health");
  }
  @GetMapping("/marketplace")
  public List<ConnectorCatalog.Entry> marketplace(Authentication auth){
    guard.require(auth, PlatformAccess.Permission.CONNECTOR_READ);
    return catalog.entries();
  }
  @PostMapping("/marketplace/custom/validate")
  public Map<String,Object> validateCustom(@RequestBody ConnectorCatalog.CustomDefinition d, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.CONNECTOR_MANAGE);
    List<String> errors = catalog.validateCustom(d);
    return Map.of("valid", errors.isEmpty(), "errors", errors);
  }
  @GetMapping("/audit")
  public List<AuditLog.Entry> audit(@RequestParam(defaultValue="50") int limit, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.AUDIT_READ);
    return audit.recent(limit);
  }
}
