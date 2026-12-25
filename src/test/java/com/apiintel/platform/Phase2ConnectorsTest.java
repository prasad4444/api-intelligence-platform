package com.apiintel.platform;
import com.apiintel.platform.connectors.*;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import com.apiintel.platform.security.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
/** Mocked transport tests — NOT live integration verification. */
class Phase2ConnectorsTest {
  static class FakeHttp implements HttpJsonClient {
    String lastUrl; Map<String,String> lastHeaders; int status = 200;
    public Response request(String m, String url, Map<String,String> h, String b){
      lastUrl = url; lastHeaders = h; return new Response(status, "{\"ok\":true}");
    }
  }
  @Test void githubMeUsesBearerAndApiBase(){
    FakeHttp f = new FakeHttp();
    Result r = new GithubHttpConnector(f).execute(new Request("me", Map.of()),
        new Context("u", null, Map.of("token","t123")));
    assertTrue(r.success()); assertEquals("https://api.github.com/user", f.lastUrl);
    assertEquals("Bearer t123", f.lastHeaders.get("Authorization"));
  }
  @Test void unconfiguredConnectorFailsHonestly(){
    Result r = new OpenAiHttpConnector(new FakeHttp()).execute(new Request("models", Map.of()),
        new Context("u", null, Map.of()));
    assertFalse(r.success()); assertTrue(r.detail().contains("not configured"));
  }
  @Test void jiraSearchPostsJql(){
    FakeHttp f = new FakeHttp();
    Result r = new JiraHttpConnector(f).execute(new Request("search", Map.of("jql","project = ABC")),
        new Context("u", null, Map.of("baseUrl","https://example.atlassian.net","token","x")));
    assertTrue(r.success()); assertTrue(f.lastUrl.endsWith("/rest/api/3/search/jql"));
  }
  @Test void ssrfBlocksMetadataAndPrivateByDefault(){
    assertThrows(IllegalArgumentException.class, () -> SsrfGuard.validate("https://169.254.169.254/latest", false));
    assertThrows(IllegalArgumentException.class, () -> SsrfGuard.validate("http://example.com", false));
  }
  @Test void viewerCannotExecuteConnectors(){
    assertFalse(PlatformAccess.allowed(Set.of(PlatformAccess.Role.VIEWER), PlatformAccess.Permission.CONNECTOR_EXECUTE));
    assertTrue(PlatformAccess.allowed(Set.of(PlatformAccess.Role.DEVELOPER), PlatformAccess.Permission.CONNECTOR_EXECUTE));
  }
}
