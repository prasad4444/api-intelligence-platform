package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*; import org.springframework.stereotype.Component;
@Component
public class ConnectorRegistry {
  private final Map<String,PlatformConnector> byId=new TreeMap<>();
  public ConnectorRegistry(List<PlatformConnector> connectors){
    for(PlatformConnector c: connectors){
      String id=c.metadata().id();
      if(byId.putIfAbsent(id,c)!=null) throw new IllegalStateException("duplicate connector id: "+id);
    }
  }
  public List<Metadata> catalog(){ return byId.values().stream().map(PlatformConnector::metadata).toList(); }
  public Optional<PlatformConnector> find(String id){ return Optional.ofNullable(byId.get(id)); }
  public Result execute(String id,Request req,Context ctx){
    return find(id).map(c->c.execute(req,ctx))
      .orElseGet(()->new Result(false,"unknown connector: "+id,null));
  }
}
