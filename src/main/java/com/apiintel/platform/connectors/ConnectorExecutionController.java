package com.apiintel.platform.connectors;
import com.apiintel.platform.audit.AuditLog;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import com.apiintel.platform.security.*;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
/** Execute/health for registered connectors. Config (incl. credentials from vault) is transient per
 * request, never persisted or logged. Permission CONNECTOR_EXECUTE enforced server-side. */
@RestController @RequestMapping("/api/platform/connectors")
public class ConnectorExecutionController {
  private final ConnectorRegistry registry; private final PermissionGuard guard; private final AuditLog audit;
  public ConnectorExecutionController(ConnectorRegistry r, PermissionGuard g, AuditLog a){ registry=r; guard=g; audit=a; }
  public record ExecuteBody(String operation, Map<String,Object> parameters, Map<String,String> config) {}
  @PostMapping("/{id}/execute")
  public Result execute(@PathVariable String id, @RequestBody ExecuteBody body, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.CONNECTOR_EXECUTE);
    Result r = registry.execute(id, new Request(body.operation(), body.parameters()),
        new Context(auth==null?null:auth.getName(), null, body.config()));
    audit.record(auth==null?null:auth.getName(), "connector.execute", id+"/"+body.operation(), r.success()?"ok":"failed");
    return r;
  }
  @PostMapping("/{id}/health")
  public Health health(@PathVariable String id, @RequestBody(required=false) Map<String,String> config, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.CONNECTOR_READ);
    return registry.find(id).map(c -> c.testConnection(new Context(auth==null?null:auth.getName(), null, config)))
        .orElseGet(() -> new Health(false, "unknown connector: " + id));
  }
}
