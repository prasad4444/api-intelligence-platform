package com.apiintel.platform.pipeline;
import com.apiintel.platform.audit.AuditLog;
import com.apiintel.platform.security.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/platform/pipelines")
public class PipelineController {
  private final PipelineEngine engine; private final PermissionGuard guard; private final AuditLog audit;
  public PipelineController(PipelineEngine e, PermissionGuard g, AuditLog a){ engine=e; guard=g; audit=a; }
  public record RunBody(PipelineEngine.Definition definition, Map<String,String> variables, Set<String> approvedNodeIds) {}
  @PostMapping("/validate")
  public Map<String,Object> validate(@RequestBody PipelineEngine.Definition d, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
    List<String> errors = engine.validate(d);
    return Map.of("valid", errors.isEmpty(), "errors", errors,
        "levels", errors.isEmpty() ? engine.levels(d).stream().map(l -> l.stream().map(PipelineEngine.Node::id).toList()).toList() : List.of());
  }
  @PostMapping("/run")
  public PipelineEngine.Execution run(@RequestBody RunBody body, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.PIPELINE_EXECUTE);
    if (body.approvedNodeIds()!=null && !body.approvedNodeIds().isEmpty())
      guard.require(auth, PlatformAccess.Permission.PIPELINE_APPROVE);
    var e = engine.run(body.definition(), body.variables(), body.approvedNodeIds());
    audit.record(auth==null?null:auth.getName(), "pipeline.run", body.definition().id(), e.status().name());
    return e;
  }
  @GetMapping("/executions")
  public List<PipelineEngine.Execution> executions(Authentication auth){
    guard.require(auth, PlatformAccess.Permission.PIPELINE_READ);
    return engine.history();
  }
}
