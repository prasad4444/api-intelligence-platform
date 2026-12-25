package com.apiintel.platform.pipeline;
import com.apiintel.platform.connectors.*;
import java.util.Map;
import org.springframework.stereotype.Component;
/** Built-in handlers that can run without external credentials. Connector-backed node types
 * (GITHUB/JIRA/DEVIN/SPLUNK/AI) are registered by their modules; absent handler = honest failure. */
@Component
public class BuiltinPipelineHandlers {
  public BuiltinPipelineHandlers(PipelineEngine engine, HttpJsonClient http){
    engine.register(PipelineEngine.NodeType.QUALITY_GATE, (node, vars) -> {
      String metric = node.config().getOrDefault("metric","coverage");
      double threshold = Double.parseDouble(node.config().getOrDefault("threshold","0"));
      double actual = Double.parseDouble(vars.getOrDefault(metric,"0"));
      if (actual < threshold) throw new IllegalStateException(
          "quality gate failed: "+metric+"="+actual+" < "+threshold);
      return "quality gate passed: "+metric+"="+actual+" >= "+threshold;
    });
    engine.register(PipelineEngine.NodeType.WEBHOOK, (node, vars) -> {
      String url = PipelineEngine.substitute(node.config().getOrDefault("url",""), vars);
      SsrfGuard.validate(url, Boolean.parseBoolean(node.config().getOrDefault("allowPrivate","false")));
      var r = http.request("POST", url, Map.of(),
          PipelineEngine.substitute(node.config().getOrDefault("body","{}"), vars));
      if (r.status() < 200 || r.status() >= 300) throw new IllegalStateException("webhook HTTP "+r.status());
      return "webhook delivered HTTP "+r.status();
    });
    engine.register(PipelineEngine.NodeType.APPROVAL, (node, vars) -> "approved");
  }
}
