package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.springframework.stereotype.Component;
@Component
public class JiraHttpConnector extends BaseHttpConnector {
  JiraHttpConnector(HttpJsonClient h){ super(h); }
  public Metadata metadata(){ return new Metadata("jira","Jira","Project management",SupportLevel.NATIVE,Mechanism.TOKEN,
      Set.of(Capability.READ,Capability.WRITE,Capability.SEARCH)); }
  public Result execute(Request r, Context c){
    try {
      String base = trimSlash(req(c,"baseUrl"));
      String auth = c.config().containsKey("email")
        ? "Basic "+Base64.getEncoder().encodeToString((c.config().get("email")+":"+req(c,"token")).getBytes(java.nio.charset.StandardCharsets.UTF_8))
        : "Bearer "+req(c,"token");
      Map<String,String> hd = Map.of("Authorization",auth);
      return switch (r.operation()) {
        case "health","me" -> call(c,"GET",base+"/rest/api/3/myself",hd,null);
        case "search" -> call(c,"POST",base+"/rest/api/3/search/jql",hd,
            "{\"jql\":\""+esc(String.valueOf(r.parameters().getOrDefault("jql","ORDER BY updated DESC")))+"\",\"maxResults\":50}");
        case "issue" -> call(c,"GET",base+"/rest/api/3/issue/"+r.parameters().get("key"),hd,null);
        default -> new Result(false,"unsupported operation: "+r.operation(),null);
      };
    } catch (Exception e){ return new Result(false,e.getMessage(),null); }
  }
}
