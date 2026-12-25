package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.springframework.stereotype.Component;
@Component
public class SplunkHttpConnector extends BaseHttpConnector {
  SplunkHttpConnector(HttpJsonClient h){ super(h); }
  public Metadata metadata(){ return new Metadata("splunk","Splunk","Observability",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,
      Set.of(Capability.READ,Capability.SEARCH)); }
  public Result execute(Request r, Context c){
    try {
      String base = trimSlash(req(c,"baseUrl"));
      Map<String,String> hd = Map.of("Authorization","Bearer "+req(c,"token"));
      return switch (r.operation()) {
        case "health" -> call(c,"GET",base+"/services/server/info?output_mode=json",hd,null);
        default -> new Result(false,"unsupported operation (search jobs require approved async workflow): "+r.operation(),null);
      };
    } catch (Exception e){ return new Result(false,e.getMessage(),null); }
  }
}
