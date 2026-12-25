package com.apiintel.platform.connectors;
import java.util.Map; import java.util.Set;
public final class ConnectorTypes {
  private ConnectorTypes(){}
  public enum SupportLevel { NATIVE, CONFIGURABLE_API, MCP, IMPORT_EXPORT, BROWSER_ASSISTED, NOT_SUPPORTED }
  public enum Mechanism { NATIVE_API, MCP, OAUTH_OIDC, TOKEN, HTTP_API, BROWSER_AUTH, PLAYWRIGHT_FALLBACK, MANUAL }
  public enum Capability { READ, WRITE, WEBHOOK, SEARCH, EXECUTE, STREAM }
  public record Metadata(String id,String displayName,String category,SupportLevel support,Mechanism mechanism,Set<Capability> capabilities){
    public Metadata{ if(id==null||id.isBlank()) throw new IllegalArgumentException("connector id required");
      capabilities=capabilities==null?Set.of():Set.copyOf(capabilities); } }
  public record Context(String userId,String workspaceId,Map<String,String> config){
    public Context{ config=config==null?Map.of():Map.copyOf(config); } }
  public record Request(String operation,Map<String,Object> parameters){
    public Request{ if(operation==null||operation.isBlank()) throw new IllegalArgumentException("operation required");
      parameters=parameters==null?Map.of():Map.copyOf(parameters); } }
  public record Health(boolean healthy,String detail){}
  public record Result(boolean success,String detail,Object data){}
}
