package com.apiintel.platform.mcp;
import com.apiintel.platform.connectors.ConnectorRegistry;
import com.apiintel.platform.marketplace.ConnectorCatalog;
import com.apiintel.platform.pipeline.PipelineEngine;
import com.apiintel.platform.security.*;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
/** Platform MCP-style JSON-RPC endpoint (section 7): tools/list + tools/call for read/validate tools.
 * Write/execute tools are intentionally not exposed here; they require the gated REST workflows. */
@RestController @RequestMapping("/api/platform/mcp")
public class McpController {
  private final ConnectorRegistry registry; private final ConnectorCatalog catalog;
  private final PipelineEngine pipelines; private final PermissionGuard guard;
  public McpController(ConnectorRegistry r, ConnectorCatalog c, PipelineEngine p, PermissionGuard g){
    registry=r; catalog=c; pipelines=p; guard=g; }
  public record RpcRequest(String jsonrpc, Object id, String method, Map<String,Object> params) {}
  @PostMapping
  public Map<String,Object> rpc(@RequestBody RpcRequest req, Authentication auth){
    guard.require(auth, PlatformAccess.Permission.CONNECTOR_READ);
    try {
      Object result = switch (req.method()==null?"":req.method()) {
        case "tools/list" -> Map.of("tools", List.of(
            tool("list_connectors","List registered connectors and support levels"),
            tool("connector_catalog","Honest marketplace capability matrix"),
            tool("pipeline_executions","Recent pipeline execution history")));
        case "tools/call" -> call(req.params());
        default -> throw new IllegalArgumentException("method not supported: "+req.method());
      };
      return Map.of("jsonrpc","2.0","id",req.id()==null?0:req.id(),"result",result);
    } catch (Exception e) {
      return Map.of("jsonrpc","2.0","id",req.id()==null?0:req.id(),
          "error", Map.of("code",-32602,"message",String.valueOf(e.getMessage())));
    }
  }
  private Map<String,Object> tool(String name, String desc){
    return Map.of("name",name,"description",desc,"inputSchema",Map.of("type","object")); }
  private Object call(Map<String,Object> params){
    String name = params==null?"":String.valueOf(params.getOrDefault("name",""));
    return switch (name) {
      case "list_connectors" -> registry.catalog();
      case "connector_catalog" -> catalog.entries();
      case "pipeline_executions" -> pipelines.history();
      default -> throw new IllegalArgumentException("unknown tool: "+name);
    };
  }
}
