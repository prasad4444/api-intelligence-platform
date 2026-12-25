package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.springframework.stereotype.Component;
/**
 * Devin (Cognition) official API adapter. Base https://api.devin.ai/v1, Bearer API key.
 * Operations: create_session {prompt} -> POST /sessions; get_session {sessionId} -> GET /sessions/{id};
 * list_sessions -> GET /sessions; health -> list_sessions. Unconfigured (no apiKey in vault-supplied
 * config) fails honestly. Live verification requires a user Devin API key; tests use fake transport.
 * Creating a session is a WRITE: callers must gate it behind pipeline approval (DEVIN node after APPROVAL).
 */
@Component
public class DevinHttpConnector extends BaseHttpConnector {
  DevinHttpConnector(HttpJsonClient h){ super(h); }
  public Metadata metadata(){ return new Metadata("devin","Devin","AI",SupportLevel.NATIVE,Mechanism.TOKEN,
      Set.of(Capability.EXECUTE,Capability.READ)); }
  public Result execute(Request r, Context c){
    try {
      String base = trimSlash(c.config().getOrDefault("baseUrl","https://api.devin.ai/v1"));
      Map<String,String> hd = Map.of("Authorization","Bearer "+req(c,"apiKey"));
      return switch (r.operation()) {
        case "health","list_sessions" -> call(c,"GET",base+"/sessions",hd,null);
        case "create_session" -> {
          String prompt = String.valueOf(r.parameters().getOrDefault("prompt",""));
          if (prompt.isBlank()) yield new Result(false,"prompt required",null);
          yield call(c,"POST",base+"/sessions",hd,"{\"prompt\":\""+esc(prompt)+"\"}");
        }
        case "get_session" -> {
          String id = String.valueOf(r.parameters().getOrDefault("sessionId",""));
          if (!id.matches("[A-Za-z0-9_-]+")) yield new Result(false,"valid sessionId required",null);
          yield call(c,"GET",base+"/sessions/"+id,hd,null);
        }
        default -> new Result(false,"unsupported operation: "+r.operation(),null);
      };
    } catch (Exception e){ return new Result(false,e.getMessage(),null); }
  }
}
