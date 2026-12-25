package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.springframework.stereotype.Component;
@Component
public class GenericRestConnector extends BaseHttpConnector {
  GenericRestConnector(HttpJsonClient h){ super(h); }
  public Metadata metadata(){ return new Metadata("generic-rest","Custom REST API","Custom",SupportLevel.CONFIGURABLE_API,Mechanism.HTTP_API,
      Set.of(Capability.READ,Capability.WRITE,Capability.EXECUTE)); }
  public Result execute(Request r, Context c){
    try {
      String base = trimSlash(req(c,"baseUrl"));
      String path = String.valueOf(r.parameters().getOrDefault("path","/"));
      if (!path.startsWith("/")) path = "/"+path;
      Map<String,String> hd = new HashMap<>();
      if (c.config().containsKey("token")) hd.put("Authorization","Bearer "+c.config().get("token"));
      String method = String.valueOf(r.parameters().getOrDefault("method","GET")).toUpperCase(Locale.ROOT);
      if (!Set.of("GET","POST","PUT","PATCH","DELETE").contains(method))
        return new Result(false,"method not allowed: "+method,null);
      Object body = r.parameters().get("body");
      return call(c, method, base+path, hd, body==null?null:String.valueOf(body));
    } catch (Exception e){ return new Result(false,e.getMessage(),null); }
  }
}
