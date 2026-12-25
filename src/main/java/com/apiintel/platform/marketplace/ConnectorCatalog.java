package com.apiintel.platform.marketplace;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.springframework.stereotype.Component;
/** Honest capability matrix (section 6): only connectors with real adapters are NATIVE/CONFIGURABLE;
 * everything else is classified by the supported route, never claimed working. */
@Component
public class ConnectorCatalog {
  public record Entry(String id, String name, String category, SupportLevel support, Mechanism mechanism, String note) {}
  public List<Entry> entries(){ return List.of(
    e("github","GitHub","Source control",SupportLevel.NATIVE,Mechanism.TOKEN,"adapter implemented; live needs user token"),
    e("jira","Jira","Project management",SupportLevel.NATIVE,Mechanism.TOKEN,"adapter implemented; live needs site+token"),
    e("splunk","Splunk","Observability",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"health adapter; search jobs pending approval workflow"),
    e("openai","OpenAI API","AI",SupportLevel.NATIVE,Mechanism.TOKEN,"adapter implemented; subscription != API access"),
    e("generic-rest","Custom REST API","Custom",SupportLevel.CONFIGURABLE_API,Mechanism.HTTP_API,"user-configured base URL + token"),
    e("devin","Devin","AI",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"official API key required; adapter not yet registered"),
    e("claude","Claude","AI",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"Anthropic API key required; via generic REST/custom"),
    e("gemini","Google Gemini","AI",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"API key required; via generic REST/custom"),
    e("ollama","Ollama","AI",SupportLevel.CONFIGURABLE_API,Mechanism.HTTP_API,"local endpoint; admin-approved private destination"),
    e("postman","Postman","API engineering",SupportLevel.IMPORT_EXPORT,Mechanism.MANUAL,"collection import/export"),
    e("openapi","Swagger/OpenAPI","API engineering",SupportLevel.IMPORT_EXPORT,Mechanism.MANUAL,"spec import/validation"),
    e("gitlab","GitLab","Source control",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"REST API; via generic REST/custom"),
    e("jenkins","Jenkins","CI/CD",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"REST API; via generic REST/custom"),
    e("confluence","Confluence","Collaboration",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"REST API; via generic REST/custom"),
    e("slack","Slack","Collaboration",SupportLevel.CONFIGURABLE_API,Mechanism.OAUTH_OIDC,"OAuth app required"),
    e("teams","Microsoft Teams","Collaboration",SupportLevel.CONFIGURABLE_API,Mechanism.OAUTH_OIDC,"Microsoft Graph OAuth required"),
    e("grafana","Grafana","Observability",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"HTTP API; via generic REST/custom"),
    e("sonarqube","SonarQube","Quality",SupportLevel.CONFIGURABLE_API,Mechanism.TOKEN,"Web API; via generic REST/custom"),
    e("stylus","Stylus","AI",SupportLevel.BROWSER_ASSISTED,Mechanism.PLAYWRIGHT_FALLBACK,"no official API assumed; user-assisted browser only"),
    e("friday","Friday.ai","AI",SupportLevel.NOT_SUPPORTED,Mechanism.MANUAL,"no verified official API — do not automate consumer UI"),
    e("chatgpt-web","ChatGPT (consumer web)","AI",SupportLevel.NOT_SUPPORTED,Mechanism.MANUAL,"use OpenAI API / MCP instead; never automate consumer site")
  ); }
  private static Entry e(String id,String n,String c,SupportLevel s,Mechanism m,String note){
    return new Entry(id,n,c,s,m,note); }
  public record CustomDefinition(String id, String name, String baseUrl, String authType,
      List<String> operations, boolean allowPrivate) {}
  public List<String> validateCustom(CustomDefinition d){
    List<String> errors = new ArrayList<>();
    if (d.id()==null || !d.id().matches("[a-z0-9][a-z0-9-]{1,48}")) errors.add("id must be lowercase slug");
    if (d.name()==null || d.name().isBlank()) errors.add("name required");
    try { com.apiintel.platform.connectors.SsrfGuard.validate(d.baseUrl(), d.allowPrivate()); }
    catch (Exception ex){ errors.add(ex.getMessage()); }
    if (!Set.of("none","bearer","api-key","basic","oauth").contains(d.authType()==null?"":d.authType()))
      errors.add("authType must be none|bearer|api-key|basic|oauth");
    if (d.operations()==null || d.operations().isEmpty()) errors.add("at least one operation required");
    return errors;
  }
}
