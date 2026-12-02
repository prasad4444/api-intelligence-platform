package com.apiintel.connectors;

import com.apiintel.integrations.AiChat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Registry for the declarative internal-AI connector templates (Phase 1,
 * chunk 4 — scenarios A and B, prompt §§10/13/18/62).
 *
 * <p>Templates live as JSON under {@code /internal-ai-templates/} on the
 * classpath (one file per provider) and follow the prompt §13 conceptual
 * schema: id / name / version / category / execution strategy /
 * authentication (type + owner + expirationAction) / operations (capability +
 * input / output) / security (approvedHosts + redactSensitiveFields +
 * approvalRequired). No core Java changes per provider: adding a provider
 * means adding one JSON template (plus its recording / credentials), never a
 * new adapter class — routing already derives from the connection's provider
 * in {@code ChatAdapters}, and template-path providers run through the
 * existing {@code TemplateChatAdapter} + {@code AiChat} validation path.
 *
 * <p>Hard rules enforced here, not by convention:
 * <ul>
 *   <li>No template may contain a real internal host or endpoint URL.
 *       Approved hosts are CONFIGURABLE placeholders ({@code ${..._HOST}}) that
 *       an administrator resolves at apply time; the only concrete hosts
 *       allowed are the public provider endpoints already used by the existing
 *       adapters ({@code graph.microsoft.com}, {@code models.github.ai},
 *       {@code api.devin.ai}).</li>
 *   <li>No template may contain a credential value of any kind. Credentials
 *       live in the Vault under scoped secret references and are supplied at
 *       connect time, never in a template.</li>
 *   <li>A template-derived connection definition is not executable until every
 *       {@code ${...}} placeholder is resolved. Unresolved placeholders are
 *       rejected by name at apply time.</li>
 *   <li>Recorded values may only fill recording-derived fields (chat path,
 *       response pointer, request template, steps, …). A recording can never
 *       change the provider, the auth type, or the base URL — those come from
 *       the template and the administrator.</li>
 * </ul>
 *
 * <p>Friday.ai is the pilot (status {@code PILOT}, strategy
 * {@code BROWSER_UI}): its host and chat path come from a Connection Studio
 * recording on the engineer's workstation. Nothing about Friday.ai's chat
 * endpoint is asserted here — no host, path, or credential is fabricated.
 */
public final class InternalAiConnectorTemplates {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** Template ids, in scenario-B order. */
  public static final List<String> IDS = List.of(
      "friday-ai", "stylus", "microsoft-copilot", "github-copilot", "devin");

  /** The only concrete hosts a template may name (public provider endpoints already used by existing adapters). */
  public static final Set<String> PUBLIC_HOSTS = Set.of(
      "graph.microsoft.com", "models.github.ai", "api.devin.ai");

  private static final Set<String> STRATEGIES = Set.of(
      "BROWSER_UI", "OFFICIAL_API", "TEMPLATE_HTTP", "MANUAL_HANDOFF");
  private static final Set<String> AUTH_TYPES = Set.of(
      "ENTERPRISE_SSO", "OAUTH2_CLIENT", "API_KEY", "BEARER_TOKEN", "NONE");
  private static final Set<String> EXPIRATION_ACTIONS = Set.of(
      "REQUEST_REAUTHENTICATION", "REFRESH_TOKEN", "FAIL_CLOSED");
  private static final Set<String> RECORDABLE_FIELDS = Set.of(
      "chatPath", "aiResponsePointer", "aiResponseFormat", "aiRequestTemplate",
      "steps", "aiMethod", "aiBodyFormat", "aiProbePath", "aiRequiresApproval",
      "name", "model", "pollIntervalMs", "maxPolls");
  private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z0-9_]+)}");
  private static final Pattern URL_HOST = Pattern.compile("https?://([^/\\s\"'?#@]+)");
  private static final Pattern CREDENTIAL_ASSIGNMENT = Pattern.compile(
      "(?i)(password|passwd|client[_-]?secret|api[_-]?key|access[_-]?token|refresh[_-]?token)\\s*[:=]\\s*\\S");
  private static final Pattern LONG_BEARER = Pattern.compile("Bearer\\s+[A-Za-z0-9._\\-]{20,}");
  private static final Pattern PRIVATE_HOST = Pattern.compile(
      "^(localhost|127\\.[0-9.]+|10\\.[0-9.]+|172\\.(1[6-9]|2[0-9]|3[01])\\.[0-9.]+|192\\.168\\.[0-9.]+|[a-z0-9.-]*\\.(local|internal|corp))$");

  private static final Map<String, ObjectNode> CACHE = new ConcurrentHashMap<>();

  private InternalAiConnectorTemplates() {}

  /** All five templates, validated, in scenario-B order. */
  public static List<ObjectNode> all() {
    var out = new ArrayList<ObjectNode>();
    for (String id : IDS) out.add(get(id));
    return List.copyOf(out);
  }

  /** One template by id, validated. Throws {@code IllegalArgumentException} for an unknown id. */
  public static ObjectNode get(String id) {
    if (id == null || !IDS.contains(id)) {
      throw new IllegalArgumentException("Unknown internal AI template: " + id);
    }
    return (ObjectNode) CACHE.computeIfAbsent(id, InternalAiConnectorTemplates::load).deepCopy();
  }

  /** Short summaries for listing (no connection block needed by callers that only pick a template). */
  public static ArrayNode summaries() {
    var out = JSON.createArrayNode();
    for (ObjectNode t : all()) {
      var s = out.addObject();
      s.put("id", t.path("id").asText());
      s.put("name", t.path("name").asText());
      s.put("version", t.path("version").asText());
      s.put("category", t.path("category").asText());
      s.put("provider", t.path("provider").asText());
      s.put("status", t.path("status").asText());
      s.set("capabilities", t.path("capabilities").deepCopy());
      s.put("strategy", t.path("execution").path("strategy").asText());
      s.put("authType", t.path("authentication").path("type").asText());
    }
    return out;
  }

  private static ObjectNode load(String id) {
    String resource = "/internal-ai-templates/" + id + ".json";
    try (InputStream in = InternalAiConnectorTemplates.class.getResourceAsStream(resource)) {
      if (in == null) throw new IllegalStateException("Template resource missing: " + resource);
      JsonNode parsed = JSON.readTree(in);
      if (!parsed.isObject()) throw new IllegalStateException("Template is not a JSON object: " + resource);
      validate((ObjectNode) parsed);
      return (ObjectNode) parsed;
    } catch (IllegalArgumentException | IllegalStateException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Cannot load internal AI template " + id, e);
    }
  }

  /**
   * Structural + secret validation for a template document. Throws
   * {@code IllegalArgumentException} naming the problem; accepts only
   * documents that could be applied safely.
   */
  public static void validate(JsonNode template) {
    if (template == null || !template.isObject()) {
      throw new IllegalArgumentException("Template must be a JSON object");
    }
    String id = template.path("id").asText("");
    if (!id.matches("[a-z0-9][a-z0-9-]{0,60}")) throw new IllegalArgumentException("Template id is missing or malformed");
    requireText(template, "name", "Template name is required");
    if (!template.path("version").asText("").matches("\\d+\\.\\d+\\.\\d+")) {
      throw new IllegalArgumentException("Template " + id + ": version must be semver (x.y.z)");
    }
    if (!"AI_PROVIDER".equals(template.path("category").asText(""))) {
      throw new IllegalArgumentException("Template " + id + ": category must be AI_PROVIDER");
    }
    String provider = template.path("provider").asText("");
    if (provider.isBlank()) throw new IllegalArgumentException("Template " + id + ": provider is required");
    var capabilities = template.path("capabilities");
    if (!capabilities.isArray() || capabilities.isEmpty()) {
      throw new IllegalArgumentException("Template " + id + ": capabilities must be a non-empty array");
    }
    boolean hasChat = false;
    for (JsonNode c : capabilities) if ("AI_CHAT".equals(c.asText())) hasChat = true;
    if (!hasChat) throw new IllegalArgumentException("Template " + id + ": capabilities must include AI_CHAT");
    var execution = template.path("execution");
    if (!STRATEGIES.contains(execution.path("strategy").asText(""))) {
      throw new IllegalArgumentException("Template " + id + ": unknown execution strategy");
    }
    if (!execution.path("requiresCorporateNetwork").isBoolean()
        || !execution.path("requiresInteractiveLogin").isBoolean()) {
      throw new IllegalArgumentException("Template " + id + ": execution must declare requiresCorporateNetwork and requiresInteractiveLogin");
    }
    var auth = template.path("authentication");
    if (!AUTH_TYPES.contains(auth.path("type").asText(""))) {
      throw new IllegalArgumentException("Template " + id + ": unknown authentication type");
    }
    if (!"CURRENT_USER".equals(auth.path("owner").asText(""))) {
      throw new IllegalArgumentException("Template " + id + ": authentication owner must be CURRENT_USER");
    }
    if (!EXPIRATION_ACTIONS.contains(auth.path("expirationAction").asText(""))) {
      throw new IllegalArgumentException("Template " + id + ": unknown authentication expirationAction");
    }
    var operations = template.path("operations");
    if (!operations.isArray() || operations.isEmpty()) {
      throw new IllegalArgumentException("Template " + id + ": operations must be a non-empty array");
    }
    for (JsonNode op : operations) {
      if (op.path("id").asText("").isBlank() || op.path("capability").asText("").isBlank()) {
        throw new IllegalArgumentException("Template " + id + ": every operation needs an id and a capability");
      }
      if (!"string".equals(op.path("input").path("prompt").path("type").asText(""))
          && !"string".equals(op.path("input").path("sessionId").path("type").asText(""))) {
        throw new IllegalArgumentException("Template " + id + ": operation " + op.path("id").asText() + " must declare a string prompt or sessionId input");
      }
      if (!"NORMALIZED_AI_RESPONSE".equals(op.path("output").path("format").asText(""))) {
        throw new IllegalArgumentException("Template " + id + ": operation output format must be NORMALIZED_AI_RESPONSE");
      }
    }
    var security = template.path("security");
    var hosts = security.path("approvedHosts");
    if (!hosts.isArray() || hosts.isEmpty()) {
      throw new IllegalArgumentException("Template " + id + ": security.approvedHosts must be a non-empty array");
    }
    for (JsonNode host : hosts) {
      String h = host.asText("");
      if (!PLACEHOLDER.matcher(h).matches() && !PUBLIC_HOSTS.contains(h)) {
        throw new IllegalArgumentException("Template " + id
            + ": approvedHosts entries must be configurable placeholders (${..._HOST}) or public provider hosts: " + h);
      }
    }
    if (!security.path("redactSensitiveFields").asBoolean(false)) {
      throw new IllegalArgumentException("Template " + id + ": security.redactSensitiveFields must be true");
    }
    requireText(security, "dataClassification", "Template " + id + ": security.dataClassification is required");
    var policies = template.path("policies");
    int timeout = policies.path("timeoutMs").asInt(-1);
    if (timeout < 1000 || timeout > 300000) {
      throw new IllegalArgumentException("Template " + id + ": policies.timeoutMs must be between 1000 and 300000");
    }
    int attempts = policies.path("retry").path("maxAttempts").asInt(-1);
    if (attempts < 0 || attempts > 5) {
      throw new IllegalArgumentException("Template " + id + ": policies.retry.maxAttempts must be between 0 and 5");
    }
    var connection = template.path("connection");
    if (!connection.isObject()) throw new IllegalArgumentException("Template " + id + ": connection block is required");
    if (!provider.equals(connection.path("provider").asText(""))) {
      throw new IllegalArgumentException("Template " + id + ": connection.provider must match the template provider");
    }
    if (connection.path("steps").isArray()) {
      for (JsonNode step : connection.path("steps")) {
        if (!Set.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(step.path("method").asText(""))) {
          throw new IllegalArgumentException("Template " + id + ": every step needs a valid HTTP method");
        }
        if (step.path("path").asText("").isBlank()) {
          throw new IllegalArgumentException("Template " + id + ": every step needs a path");
        }
      }
    }
    // Template-path providers must pass the platform's own request-template validation.
    if (connection.path("aiChatEnabled").asBoolean(false)) {
      AiChat.request((ObjectNode) connection.deepCopy(), "Template validation probe");
    }
    // No secrets, no real internal hosts, anywhere in the document.
    scanForSecretsAndHosts(template, id);
  }

  private static void requireText(JsonNode node, String field, String message) {
    if (node.path(field).asText("").isBlank()) throw new IllegalArgumentException(message);
  }

  /** Walk every string value: reject credential material and non-placeholder, non-public hosts. */
  static void scanForSecretsAndHosts(JsonNode node, String templateId) {
    if (node.isTextual()) {
      String value = node.asText();
      if (CREDENTIAL_ASSIGNMENT.matcher(value).find()) {
        throw new IllegalArgumentException("Template " + templateId + ": credential material is not allowed in a template: " + truncate(value));
      }
      if (LONG_BEARER.matcher(value).find()) {
        throw new IllegalArgumentException("Template " + templateId + ": bearer token material is not allowed in a template");
      }
      Matcher urls = URL_HOST.matcher(value);
      while (urls.find()) {
        String hostPort = urls.group(1).toLowerCase(Locale.ROOT);
        String host = hostPort.contains(":") ? hostPort.substring(0, hostPort.indexOf(':')) : hostPort;
        if (value.contains("@") && value.indexOf('@') < value.indexOf("://") + 3 + hostPort.length()) {
          throw new IllegalArgumentException("Template " + templateId + ": URLs must not carry userinfo/credentials");
        }
        if (!PUBLIC_HOSTS.contains(host) && !PLACEHOLDER.matcher(host).matches()) {
          throw new IllegalArgumentException("Template " + templateId + ": concrete host is not an approved public provider host: " + host);
        }
        if (PRIVATE_HOST.matcher(host).matches()) {
          throw new IllegalArgumentException("Template " + templateId + ": private/internal host must be a configurable placeholder, not a literal: " + host);
        }
      }
      if (value.contains("://") && !URL_HOST.matcher(value).find()) {
        throw new IllegalArgumentException("Template " + templateId + ": malformed URL in template: " + truncate(value));
      }
    } else if (node.isArray()) {
      for (JsonNode child : node) scanForSecretsAndHosts(child, templateId);
    } else if (node.isObject()) {
      var fields = node.fields();
      while (fields.hasNext()) scanForSecretsAndHosts(fields.next().getValue(), templateId);
    }
  }

  private static String truncate(String value) {
    return value.length() <= 80 ? value : value.substring(0, 80) + "…";
  }

  /**
   * Build the executable connection definition for a template.
   *
   * @param templateId one of {@link #IDS}
   * @param baseUrl the approved base URL for this deployment (e.g. the host
   *     recorded on the workstation, or the public provider base URL). HTTPS
   *     is required except for a loopback fixture URL used by tests.
   * @param recorded recording-derived overrides (chat path, response pointer,
   *     request template, steps, …) — may be null. Only
   *     {@code RECORDABLE_FIELDS} may be overridden; a recording can never
   *     change the provider, auth type, or base URL.
   * @return the connection definition JSON (fields as accepted by
   *     {@code ConnectionService}: provider, baseUrl, authType, chatPath,
   *     aiMethod, aiRequestTemplate, aiResponsePointer, steps, …), plus
   *     {@code templateId} / {@code templateVersion} traceability and the
   *     resolved {@code approvedHost}.
   * @throws IllegalArgumentException if any {@code ${...}} placeholder is
   *     still unresolved, the base URL is malformed / carries credentials, or
   *     the recording tries to override a non-recordable field.
   */
  public static ObjectNode toConnectionDefinition(String templateId, String baseUrl, ObjectNode recorded) {
    ObjectNode template = get(templateId);
    URI base = checkedBaseUrl(baseUrl, templateId);
    ObjectNode definition = (ObjectNode) template.path("connection").deepCopy();
    stripNotes(definition);
    definition.put("baseUrl", baseUrl);
    definition.put("templateId", templateId);
    definition.put("templateVersion", template.path("version").asText());
    definition.put("approvedHost", base.getHost());
    if (recorded != null) {
      var fields = recorded.fields();
      while (fields.hasNext()) {
        var field = fields.next();
        if (!RECORDABLE_FIELDS.contains(field.getKey())) {
          throw new IllegalArgumentException("Template " + templateId
              + ": recorded values may not override '" + field.getKey() + "' (provider, auth type and base URL come from the template and the administrator)");
        }
        definition.set(field.getKey(), field.getValue().deepCopy());
      }
    }
    assertNoPlaceholders(definition, templateId);
    if (definition.path("aiChatEnabled").asBoolean(false)) {
      // Same check IntegrationService.save runs for AI connections.
      AiChat.request((ObjectNode) definition.deepCopy(), "Connection configuration check");
    }
    return definition;
  }

  /**
   * Validate a recorded connector the way the Friday.ai pilot requires:
   * resolve the template with the recorded values, then prove the request
   * template and the response pointer work against a safe fixture response
   * without ever calling the live provider. Returns the text the pointer
   * selects from the fixture (the normalized-response text).
   *
   * @throws IllegalArgumentException for template-path connectors that fail
   *     any check, and for adapter-routed providers (copilot /
   *     github-copilot / devin), whose validation is the live provider verify
   *     probe in {@code ConnectionService.verify()}, not this path.
   */
  public static String validateRecorded(String templateId, String baseUrl, ObjectNode recorded,
                                        JsonNode fixtureResponse, String safePrompt) {
    ObjectNode definition = toConnectionDefinition(templateId, baseUrl, recorded);
    if (!definition.path("aiChatEnabled").asBoolean(false)) {
      throw new IllegalArgumentException("Template " + templateId
          + " is routed to a dedicated adapter; validate it with the live provider verify probe, not the recording path");
    }
    String prompt = safePrompt == null || safePrompt.isBlank()
        ? "Connectivity check. Reply with OK." : safePrompt;
    if (prompt.length() > 20000) throw new IllegalArgumentException("Safe test prompt is too large");
    AiChat.request((ObjectNode) definition.deepCopy(), prompt);
    if (fixtureResponse == null || fixtureResponse.isNull()) {
      throw new IllegalArgumentException("A fixture response is required to validate the response pointer");
    }
    JsonNode selected = AiChat.response(definition, fixtureResponse);
    return selected.isTextual() ? selected.asText() : selected.toString();
  }

  private static URI checkedBaseUrl(String baseUrl, String templateId) {
    if (baseUrl == null || baseUrl.isBlank()) {
      throw new IllegalArgumentException("Template " + templateId + ": an approved base URL is required (supply the recorded host or the public provider base URL)");
    }
    URI uri;
    try {
      uri = URI.create(baseUrl.trim());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Template " + templateId + ": base URL is malformed: " + baseUrl);
    }
    if (!Set.of("http", "https").contains(uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT))) {
      throw new IllegalArgumentException("Template " + templateId + ": base URL must be http(s): " + baseUrl);
    }
    if (uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
      throw new IllegalArgumentException("Template " + templateId + ": base URL must not carry credentials, a query string, or a fragment");
    }
    String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    if (host.isBlank()) throw new IllegalArgumentException("Template " + templateId + ": base URL needs a host");
    boolean loopback = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
    if (!loopback && !"https".equalsIgnoreCase(uri.getScheme())) {
      throw new IllegalArgumentException("Template " + templateId + ": non-loopback base URLs must use https");
    }
    if (PLACEHOLDER.matcher(baseUrl).find()) {
      throw new IllegalArgumentException("Template " + templateId + ": base URL still contains a placeholder — supply the approved host");
    }
    return uri;
  }

  private static void assertNoPlaceholders(JsonNode node, String templateId) {
    if (node.isTextual()) {
      Matcher m = PLACEHOLDER.matcher(node.asText());
      if (m.find()) {
        throw new IllegalArgumentException("Template " + templateId
            + ": unresolved placeholder ${" + m.group(1) + "} — supply the recorded value before applying");
      }
    } else if (node.isArray()) {
      for (JsonNode child : node) assertNoPlaceholders(child, templateId);
    } else if (node.isObject()) {
      var fields = node.fields();
      while (fields.hasNext()) assertNoPlaceholders(fields.next().getValue(), templateId);
    }
  }

  /** Documentation-only "notes" fields are stripped from the executable definition. */
  private static void stripNotes(JsonNode node) {
    if (node.isObject()) {
      ((ObjectNode) node).remove("notes");
      var fields = node.fields();
      while (fields.hasNext()) stripNotes(fields.next().getValue());
    } else if (node.isArray()) {
      for (JsonNode child : node) stripNotes(child);
    }
  }
}
