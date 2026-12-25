package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.springframework.stereotype.Component;
@Component
public class GithubHttpConnector extends BaseHttpConnector {
  GithubHttpConnector(HttpJsonClient h){ super(h); }
  public Metadata metadata(){ return new Metadata("github","GitHub","Source control",SupportLevel.NATIVE,Mechanism.TOKEN,
      Set.of(Capability.READ,Capability.WRITE,Capability.SEARCH)); }
  public Result execute(Request r, Context c){
    try {
      Map<String,String> hd = Map.of("Authorization","Bearer "+req(c,"token"),"X-GitHub-Api-Version","2022-11-28");
      String base = trimSlash(c.config().getOrDefault("baseUrl","https://api.github.com"));
      return switch (r.operation()) {
        case "health","me" -> call(c,"GET",base+"/user",hd,null);
        case "repos" -> call(c,"GET",base+"/user/repos?per_page=50",hd,null);
        case "search-issues" -> call(c,"GET",base+"/search/issues?q="+java.net.URLEncoder.encode(
            String.valueOf(r.parameters().getOrDefault("q","")), java.nio.charset.StandardCharsets.UTF_8),hd,null);
        default -> new Result(false,"unsupported operation: "+r.operation(),null);
      };
    } catch (Exception e){ return new Result(false,e.getMessage(),null); }
  }
}
