package com.apiintel.platform;
import com.apiintel.platform.connectors.*;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
/** Mocked transport tests — NOT live Devin/OAuth verification (needs user credentials). */
class Phase6ContinueTest {
  static class FakeHttp implements HttpJsonClient {
    String lastUrl, lastBody; Map<String,String> lastHeaders;
    public Response request(String m,String url,Map<String,String> h,String b){
      lastUrl=url; lastHeaders=h; lastBody=b; return new Response(200,"{\"ok\":true}"); }
  }
  @Test void devinCreateSessionUsesOfficialApi(){
    FakeHttp f=new FakeHttp();
    Result r=new DevinHttpConnector(f).execute(new Request("create_session",Map.of("prompt","fix tests")),
        new Context("u",null,Map.of("apiKey","k123")));
    assertTrue(r.success()); assertEquals("https://api.devin.ai/v1/sessions",f.lastUrl);
    assertTrue(f.lastBody.contains("fix tests"));
  }
  @Test void devinUnconfiguredFailsHonestly(){
    Result r=new DevinHttpConnector(new FakeHttp()).execute(new Request("list_sessions",Map.of()),
        new Context("u",null,Map.of()));
    assertFalse(r.success()); assertTrue(r.detail().contains("not configured"));
  }
  @Test void devinRejectsBadSessionId(){
    Result r=new DevinHttpConnector(new FakeHttp()).execute(new Request("get_session",Map.of("sessionId","../etc")),
        new Context("u",null,Map.of("apiKey","k")));
    assertFalse(r.success());
  }
}
