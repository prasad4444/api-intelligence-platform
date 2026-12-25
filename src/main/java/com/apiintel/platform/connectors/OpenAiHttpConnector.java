package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.springframework.stereotype.Component;
@Component
public class OpenAiHttpConnector extends BaseHttpConnector {
  OpenAiHttpConnector(HttpJsonClient h){ super(h); }
  public Metadata metadata(){ return new Metadata("openai","OpenAI API","AI",SupportLevel.NATIVE,Mechanism.TOKEN,
      Set.of(Capability.EXECUTE,Capability.STREAM)); }
  public Result execute(Request r, Context c){
    try {
      String base = trimSlash(c.config().getOrDefault("baseUrl","https://api.openai.com/v1"));
      Map<String,String> hd = Map.of("Authorization","Bearer "+req(c,"apiKey"));
      return switch (r.operation()) {
        case "health","models" -> call(c,"GET",base+"/models",hd,null);
        case "chat" -> call(c,"POST",base+"/chat/completions",hd,
          "{\"model\":\""+esc(c.config().getOrDefault("model","gpt-4o-mini"))+"\",\"messages\":[{\"role\":\"user\",\"content\":\""
          +esc(String.valueOf(r.parameters().getOrDefault("prompt","")))+"\"}]}");
        default -> new Result(false,"unsupported operation: "+r.operation(),null);
      };
    } catch (Exception e){ return new Result(false,e.getMessage(),null); }
  }
}
