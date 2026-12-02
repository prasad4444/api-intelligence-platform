package com.apiintel.integrations;

import com.apiintel.network.NetworkGuard;
import com.apiintel.diagnostics.ApiRequestLog;
import com.apiintel.diagnostics.OutboundLog;
import com.apiintel.policy.PolicyService;
import com.apiintel.security.Vault;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.*;
import reactor.core.publisher.Flux;
import reactor.netty.http.client.HttpClient;

@Service
public class IntegrationService {
  @org.springframework.beans.factory.annotation.Autowired
  private OutboundLog outbound = new OutboundLog();


  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private org.springframework.context.ApplicationEventPublisher publisher;

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private com.apiintel.connectors.DriftMonitor driftMonitor;

  public record PullRequestCreated(ObjectNode payload, String actor) {}

  @org.springframework.beans.factory.annotation.Autowired(required=false)
  private WindowsAuthTransport windows;
  /**
   * Policy modes (§55). Optional injection following the {@code windows}
   * pattern above: when Spring does not supply one, the permissive default
   * means no modes are active and behaviour is unchanged.
   */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private PolicyService policies = PolicyService.permissive();

  public void policies(PolicyService policies) {
    this.policies = policies;
  }

  private final RecordStore store;
  private final Vault vault;
  private final NetworkGuard guard;
  private final ApprovedHosts approved;
  private final String friday;

  @org.springframework.beans.factory.annotation.Autowired
  public IntegrationService(
    RecordStore s,
    Vault v,
    NetworkGuard g,
    ApprovedHosts approved,
    @Value("${platform.friday-url}") String friday
  ) {
    store = s;
    vault = v;
    guard = g;
    this.approved = approved;
    this.friday = friday;
  }

  /** Test helper that bootstraps a dynamic allowlist from a comma-separated host string. */
  public IntegrationService(RecordStore s, Vault v, NetworkGuard g, String hosts, String friday) {
    this(s, v, g, new ApprovedHosts(s, g, hosts, "", friday), friday);
  }

  public JsonNode chat(String id, String prompt, String actor) {
    authorize(id);
    if (prompt.length() > 20000) throw new IllegalArgumentException("Prompt is too large");
    return chat(config(id), prompt, actor);
  }

  public JsonNode chat(ObjectNode c, String prompt, String actor) {
    // Policy mode (§55): this is the choke point for every AI provider call
    // (AI Tools sends, AI drafts, the template chat adapter). Refuse before
    // any outbound call.
    policies.requireExternalAiAllowed(c);
    String provider = c.path("provider").asText();
    if (prompt.length() > 180000) throw new IllegalArgumentException("Contract context is too large. Select a smaller scope");
    if (prompt.isBlank()) throw new IllegalArgumentException("Enter a prompt");
    if (c.path("aiChatEnabled").asBoolean()) {
      if (c.path("aiRequiresApproval").asBoolean()) throw new IllegalArgumentException("Use AI Tools to propose this task for approval");
      String method = AiEndpointSettings.method(c);
      var payload = method.equals("POST") ? AiChat.request(c, prompt) : null;
      JsonNode response;
      if (payload != null && multipart(c)) {
        response = callMultipart(c, c.path("chatPath").asText(), payload, actor, true);
      } else {
        response = call(c, method, c.path("chatPath").asText(), payload, actor, true);
      }
      return store.parse("{}").set("response", AiChat.response(c, response));
    }
    var b = store.parse("{}");
    b.put("model", c.path("model").asText(""));
    String path;
    switch (provider) {
      case "openai", "azure" -> {
        var m = b.putArray("messages").addObject();
        m.put("role", "user");
        m.put("content", prompt);
        path = c.path("chatPath").asText("/v1/chat/completions");
      }
      case "anthropic" -> {
        b.put("max_tokens", 1024);
        var m = b.putArray("messages").addObject();
        m.put("role", "user");
        m.put("content", prompt);
        path = "/v1/messages";
      }
      case "ollama" -> {
        b.put("prompt", prompt);
        b.put("stream", false);
        path = "/api/generate";
      }
      default -> throw new IllegalArgumentException(
        "Use the connector action editor for this provider"
      );
    }
    return call(c, "POST", path, b, actor);
  }

  public ObjectNode config(String id) {
    try {
      return store.get("connections", id);
    } catch (org.springframework.web.server.ResponseStatusException missing) {
      if (missing.getStatusCode() != org.springframework.http.HttpStatus.NOT_FOUND) throw missing;
      return store.get("integrations", id);
    }
  }

  public ObjectNode publicDefinition(ObjectNode c) {
    var view = c.deepCopy();
    view.remove(java.util.List.of("token", "password", "clientSecret", "credential"));
    view.put("kind", "definition");
    return view;
  }

  public void authorize(String id) {
    var a =
      org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    if (
      a == null
    ) throw new org.springframework.security.access.AccessDeniedException(
      "Authentication required"
    );
    var c = config(id);
    if (c.path("ownerId").isTextual() && !c.path("ownerId").asText().isBlank()) {
      if (a.getName().equals(c.path("owner").asText())) return;
      throw new org.springframework.security.access.AccessDeniedException(
        "This connection belongs to another user"
      );
    }
    if (
      a
        .getAuthorities()
        .stream()
        .anyMatch(r -> r.getAuthority().equals("ROLE_ADMIN"))
    ) return;
    for (var role : c.path("allowedRoles"))
      if (
        a
          .getAuthorities()
          .stream()
          .anyMatch(r -> r.getAuthority().equals("ROLE_" + role.asText()))
      ) return;
    throw new org.springframework.security.access.AccessDeniedException(
      "Your role cannot use this connection"
    );
  }

  public ObjectNode save(ObjectNode c, String actor) {
    String type = c.path("authType").asText("NONE");
    if (
      !Set.of("NONE", "BEARER", "BASIC", "AUTHORIZATION", "JIRA_TOKEN", "API_KEY", "OAUTH2_CLIENT", "WINDOWS").contains(
        type
      )
    ) throw new IllegalArgumentException("Unsupported authentication type");
    if (
      c.has("token") || c.has("password") || c.has("clientSecret")
    ) throw new IllegalArgumentException(
      "Store credentials in the vault, then reference their name"
    );
    URI base = target(c, "");
    if (Set.of("AUTHORIZATION", "JIRA_TOKEN").contains(type) && !"https".equals(base.getScheme())) {
      throw new IllegalArgumentException("Use an HTTPS URL for this credential");
    }
    if (c.path("aiChatEnabled").asBoolean()) {
      AiEndpointSettings.validate(c);
      AiChat.validatePath(c, "chatPath");
      if (AiEndpointSettings.method(c).equals("POST")) AiChat.request(c, "Connection configuration check");
      else if (c.path("aiRequiresApproval").asBoolean() || c.path("testGenerationEnabled").asBoolean()) {
        throw new IllegalArgumentException("GET endpoints are read-only and cannot propose tasks or generate test drafts");
      }
      if (c.path("aiRequiresApproval").asBoolean() && c.path("testGenerationEnabled").asBoolean()) {
        throw new IllegalArgumentException("Task endpoints cannot generate test drafts synchronously");
      }
      target(c, c.path("chatPath").asText());
      if (!c.path("aiProbePath").asText().isBlank()) {
        AiChat.validatePath(c, "aiProbePath");
        target(c, c.path("aiProbePath").asText());
      }
      if (c.has("aiHeaders") && !c.path("aiHeaders").isEmpty() && type.equals("WINDOWS")) {
        throw new IllegalArgumentException("Custom AI headers are not supported in Windows transport");
      }
      if (c.has("aiMethod") && !base.getScheme().equals("https") &&
          (!type.equals("NONE") || c.path("aiHeaders").toString().contains("{{vault:"))) {
        throw new IllegalArgumentException("Use HTTPS for company connections that send credentials");
      }
    }
    if (type.equals("JIRA_TOKEN") && (!Set.of("jira", "confluence").contains(c.path("provider").asText()) ||
        c.path("jiraEmail").asText().isBlank())) {
      throw new IllegalArgumentException("Enter the Atlassian account email for a Jira or Confluence Cloud API token");
    }
    // ADR-01 (F-SEC-01): saving a central connector NEVER approves its
    // host. A private base URL is rejected by target()/validateConnectorBase
    // below unless an administrator approved it first via the admin-only,
    // audited private-host action (POST /api/admin/private-hosts).
    return store.save("integrations", c, actor);
  }

  private URI target(ObjectNode c, String path) {
    if (c.path("authType").asText().equals("WINDOWS")) {
      if (windows == null) throw new IllegalArgumentException("Windows authentication transport is unavailable");
      windows.validate(c, URI.create(c.path("baseUrl").asText()));
      return approved.join(c, path);
    }
    return approved.validateConnectorBase(c, path);
  }

  private WebClient client(ObjectNode c) {
    boolean local =
      c.path("provider").asText().equals("friday") &&
      c.path("baseUrl").asText().equals(friday);
    var http = HttpClient.create()
      .followRedirect(false)
      .responseTimeout(Duration.ofSeconds(30))
      .doOnConnected(x -> {
        if (!local) approved.checkConnectedAddress(
          c.path("baseUrl").asText(),
          ((InetSocketAddress) x.channel().remoteAddress()).getAddress()
        );
      });
    return WebClient.builder()
      .clientConnector(new ReactorClientHttpConnector(http))
      .codecs(x -> x.defaultCodecs().maxInMemorySize(2 * 1024 * 1024))
      .build();
  }

  private void auth(ObjectNode c, HttpHeaders h) {
    String type = c.path("authType").asText("NONE");
    String secret = type.equals("NONE") ? "" : credential(c);
    if (
      !type.equals("NONE") && secret.isBlank()
    ) throw new IllegalArgumentException(
      c.path("ownerId").isTextual()
        ? "Connect your own account before using this provider"
        : "Add the credential in the vault first"
    );
    switch (type) {
      case "BEARER" -> h.setBearerAuth(secret.trim().replaceFirst("(?i)^Bearer +", ""));
      case "AUTHORIZATION" -> h.set(HttpHeaders.AUTHORIZATION, secret.trim());
      case "JIRA_TOKEN" -> h.setBasicAuth(c.path("jiraEmail").asText().trim(), secret.trim(), StandardCharsets.UTF_8);
      case "BASIC" -> h.set(
        "Authorization",
        "Basic " +
          Base64.getEncoder().encodeToString(
            secret.getBytes(StandardCharsets.UTF_8)
          )
      );
      case "API_KEY" -> {
        String header = c.path("headerName").asText("X-API-Key");
        if (
          !header.matches("(?i)(x-[a-z0-9-]+|api-key)")
        ) throw new IllegalArgumentException(
          "API key header must be X-* or api-key"
        );
        h.set(header, secret);
      }
      case "OAUTH2_CLIENT" -> {
        String path = c.path("tokenPath").asText("/oauth/token");
        var form = new org.springframework.util.LinkedMultiValueMap<
          String,
          String
        >();
        form.add("grant_type", "client_credentials");
        form.add("client_id", c.path("clientId").asText());
        form.add("client_secret", secret);
        form.add("scope", c.path("scope").asText());
        var response = client(c)
          .post()
          .uri(target(c, path))
          .contentType(MediaType.APPLICATION_FORM_URLENCODED)
          .bodyValue(form)
          .retrieve()
          .bodyToMono(JsonNode.class)
          .block(Duration.ofSeconds(35));
        if (
          response == null || !response.hasNonNull("access_token")
        ) throw new IllegalArgumentException(
          "Token endpoint returned no access_token"
        );
        h.setBearerAuth(response.path("access_token").asText());
      }
      default -> {
      }
    }
  }

  public JsonNode call(
    ObjectNode c,
    String method,
    String path,
    JsonNode payload,
    String actor
  ) {
    return call(c, method, path, payload, actor, false);
  }

  /** A provider response together with its headers (e.g. GitHub's {@code x-oauth-scopes}). */
  public record CallResult(JsonNode body, HttpHeaders headers) {}

  /** Like {@link #call(ObjectNode, String, String, JsonNode, String)} but also returns the response headers. */
  public CallResult callWithHeaders(
    ObjectNode c,
    String method,
    String path,
    JsonNode payload,
    String actor
  ) {
    return callWithHeaders(c, method, path, payload, actor, false);
  }

  public JsonNode callAi(ObjectNode config, JsonNode payload, String actor) {
    if (config.path("aiRequiresApproval").asBoolean() || !AiEndpointSettings.method(config).equals("POST")) {
      throw new IllegalArgumentException("This endpoint cannot generate a test draft synchronously");
    }
    if (multipart(config)) {
      return callMultipart(config, config.path("chatPath").asText(), payload, actor, true);
    }
    return call(config, "POST", config.path("chatPath").asText(), payload, actor, true);
  }

  /** Posts a JSON object as multipart/form-data (one part per top-level field). */
  public JsonNode callMultipart(ObjectNode c, String path, JsonNode payload, String actor) {
    return callMultipart(c, path, payload, actor, false);
  }

  ObjectNode proposeAi(ObjectNode config, String prompt, String actor) {
    String id = config.path("id").asText();
    // Policy mode (§55): MANUAL_APPROVAL_REQUIRED forces the proposal path
    // even for endpoints that do not set aiRequiresApproval themselves.
    if (!config.path("aiChatEnabled").asBoolean()
        || (!config.path("aiRequiresApproval").asBoolean() && !policies.manualApprovalRequired())) {
      throw new IllegalArgumentException("Configure this endpoint to require approval");
    }
    var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null || authentication.getAuthorities().stream().noneMatch(role ->
        Set.of("ROLE_ADMIN", "ROLE_DEVELOPER", "ROLE_TESTER").contains(role.getAuthority()))) {
      throw new org.springframework.security.access.AccessDeniedException("Your role cannot propose external tasks");
    }
    var action = store.parse("{}").put("method", "POST").put("path", config.path("chatPath").asText())
      .put("aiConfiguredRequest", true);
    action.set("body", AiChat.request(config, prompt));
    return propose(config, id, action, actor);
  }

  public JsonNode testAi(ObjectNode c, String actor) {
    // Policy mode (§55): a provider test is still a provider call.
    policies.requireExternalAiAllowed(c);
    String probe = c.path("aiProbePath").asText();
    if (!probe.isBlank()) {
      AiChat.validatePath(c, "aiProbePath");
      return call(c, "GET", probe, null, actor, true);
    }
    if (c.path("aiRequiresApproval").asBoolean()) throw new IllegalArgumentException("Configure a read-only probe to test a task endpoint");
    return chat(c, "Connectivity check. Reply with OK.", actor);
  }

  private static boolean multipart(ObjectNode config) {
    String format = config.path("aiBodyFormat").asText("").trim().toLowerCase(Locale.ROOT);
    if (format.equals("multipart") || format.equals("multipart/form-data")) return true;
    var headers = config.path("aiHeaders");
    if (!headers.isObject()) return false;
    var iterator = headers.fields();
    while (iterator.hasNext()) {
      var header = iterator.next();
      if (header.getKey().equalsIgnoreCase(HttpHeaders.CONTENT_TYPE)
          && header.getValue().asText("").toLowerCase(Locale.ROOT).contains("multipart/form-data")) {
        return true;
      }
    }
    return false;
  }

  private JsonNode callMultipart(ObjectNode c, String path, JsonNode payload, String actor, boolean ai) {
    if (payload == null || !payload.isObject()) {
      throw new IllegalArgumentException("Multipart AI requests need a JSON object template; each top-level field becomes a form part");
    }
    if (c.path("authType").asText().equals("WINDOWS")) {
      throw new IllegalArgumentException("Multipart requests are not supported with Windows authentication; use JSON or an approved API token gateway");
    }
    URI uri = checkedTarget(c, path);
    String id = ApiRequestLog.requestId();
    long started = System.nanoTime();
    store.audit(actor, "integration:POST", c.path("id").asText());
    boolean dispatched = false;
    var credentials = new HttpHeaders();
    try {
      auth(c, credentials);
      if (ai) AiEndpointSettings.apply(c, credentials, vault);
      credentials.remove(HttpHeaders.CONTENT_TYPE);
      outbound.start("connector", "POST", uri, OutboundLog.scheme(credentials.getFirst(HttpHeaders.AUTHORIZATION)),
          OutboundLog.hasCredentialHeader(credentials), !credentials.isEmpty(), false);
      dispatched = true;
      var body = new MultipartBodyBuilder();
      payload.fields().forEachRemaining(field -> {
        JsonNode value = field.getValue();
        if (value.isTextual() || value.isNumber() || value.isBoolean()) {
          body.part(field.getKey(), value.asText());
        } else if (value.isBinary()) {
          try {
            body.part(field.getKey(), new ByteArrayResource(value.binaryValue()) {
              @Override public String getFilename() { return field.getKey(); }
            }).contentType(MediaType.APPLICATION_OCTET_STREAM);
          } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Invalid binary multipart field: " + field.getKey());
          }
        } else {
          body.part(field.getKey(), value.toString()).contentType(MediaType.APPLICATION_JSON);
        }
      });
      var entity = client(c)
        .post()
        .uri(uri)
        .headers(h -> {
          h.addAll(credentials);
          if (!h.containsKey(HttpHeaders.ACCEPT)) h.set(HttpHeaders.ACCEPT, c.path("aiResponseFormat").asText().equals("sse")
            ? "application/json, text/event-stream" : "application/json");
        })
        .body(BodyInserters.fromMultipartData(body.build()))
        .retrieve()
        .onStatus(HttpStatusCode::is3xxRedirection, ClientResponse::createException)
        .toEntity(String.class)
        .block(Duration.ofSeconds(35));
      int status = entity.getStatusCode().value();
      outbound.result(id, "connector", "POST", uri, status, OutboundLog.challenge(entity.getHeaders()), started, OutboundLog.statusReason(status));
      String raw = entity.getBody() == null ? "{}" : entity.getBody();
      for (var header : credentials.entrySet()) for (String value : header.getValue()) {
        var declared = c.path("aiHeaders").path(header.getKey());
        if (ai && declared.isTextual() && !declared.asText().startsWith("{{vault:")) continue;
        if (value.isBlank()) continue;
        raw = redact(raw, value);
        if (value.matches("(?i)^(Bearer|Basic) .+")) raw = redact(raw, value.substring(value.indexOf(' ') + 1));
      }
      try {
        return new ObjectMapper().readTree(raw);
      } catch (Exception e) {
        return TextNode.valueOf(raw);
      }
    } catch (WebClientResponseException e) {
      int status = e.getStatusCode().value();
      outbound.result(id, dispatched ? "connector" : "connector-token", "POST", uri, status,
          OutboundLog.challenge(e.getHeaders()), started, OutboundLog.statusReason(status));
      String advice = switch (e.getStatusCode().value()) {
        case 301, 302, 303, 307, 308 -> "use the final API URL and verify the credential";
        case 401 -> "check the authorization scheme and replace expired credentials";
        case 403 -> "check token scopes and the account's permissions";
        case 404 -> "check the endpoint URL and API version";
        case 429 -> "the provider rate limit was reached";
        default -> "check the configured endpoint and multipart form fields";
      };
      String detail = providerDetail(e, credentials);
      throw new IllegalArgumentException("Provider returned HTTP " + e.getStatusCode().value() + ". " + advice
        + (detail.isEmpty() ? "" : " Provider response: " + detail));
    } catch (IllegalArgumentException e) {
      if (dispatched) outbound.result(id, "connector", "POST", uri, 0, "none", started, OutboundLog.failure(e));
      else outbound.rejected("connector", "connector_credential", e);
      throw e;
    } catch (Exception e) {
      outbound.result(id, dispatched ? "connector" : "connector-token", "POST", uri, 0, "none", started, OutboundLog.failure(e));
      throw new IllegalArgumentException("Provider request failed (" + OutboundLog.failure(e) + ")");
    }
  }

  private JsonNode call(ObjectNode c, String method, String path, JsonNode payload, String actor, boolean ai) {
    return callWithHeaders(c, method, path, payload, actor, ai).body();
  }

  private CallResult callWithHeaders(ObjectNode c, String method, String path, JsonNode payload, String actor, boolean ai) {
    if (payload != null && multipart(c)) {
      return new CallResult(callMultipart(c, path, payload, actor, ai), new HttpHeaders());
    }
    URI uri = checkedTarget(c, path);
    String verb = HttpMethod.valueOf(method).name();
    String id = ApiRequestLog.requestId();
    long started = System.nanoTime();
    store.audit(actor, "integration:" + verb, c.path("id").asText());
    if (c.path("authType").asText().equals("WINDOWS")) {
      if (windows == null) throw new IllegalArgumentException("Windows authentication transport is unavailable");
      return new CallResult(windows.call(c, uri, verb, payload), new HttpHeaders());
    }

    boolean dispatched = false;
    var credentials = new HttpHeaders();
    try {
      auth(c, credentials);
      if (ai) AiEndpointSettings.apply(c, credentials, vault);
      outbound.start("connector", verb, uri, OutboundLog.scheme(credentials.getFirst(HttpHeaders.AUTHORIZATION)),
          OutboundLog.hasCredentialHeader(credentials), !credentials.isEmpty(), false);
      dispatched = true;
      var request = client(c)
        .method(HttpMethod.valueOf(method))
        .uri(uri)
        .headers(h -> {
          h.addAll(credentials);
          if (!h.containsKey(HttpHeaders.CONTENT_TYPE) && payload != null) h.setContentType(MediaType.APPLICATION_JSON);
          if (!h.containsKey(HttpHeaders.ACCEPT)) h.set(HttpHeaders.ACCEPT, c.path("aiResponseFormat").asText().equals("sse")
            ? "application/json, text/event-stream" : "application/json");
          if (c.path("provider").asText().equals("anthropic")) h.set(
            "anthropic-version",
            "2023-06-01"
          );
        });
      var response = payload == null ? request.retrieve() : request.bodyValue(payload.toString()).retrieve();
      var entity = response.onStatus(HttpStatusCode::is3xxRedirection, ClientResponse::createException)
        .toEntity(String.class).block(Duration.ofSeconds(35));
      int status = entity.getStatusCode().value();
      outbound.result(id, "connector", verb, uri, status, OutboundLog.challenge(entity.getHeaders()), started, OutboundLog.statusReason(status));
      String raw = entity.getBody() == null ? "{}" : entity.getBody();
      for (var header : credentials.entrySet()) for (String value : header.getValue()) {
        var declared = c.path("aiHeaders").path(header.getKey());
        if (ai && declared.isTextual() && !declared.asText().startsWith("{{vault:")) continue;
        if (value.isBlank()) continue;
        raw = redact(raw, value);
        if (value.matches("(?i)^(Bearer|Basic) .+")) raw = redact(raw, value.substring(value.indexOf(' ') + 1));
      }
      JsonNode parsed;
      try {
        parsed = new ObjectMapper().readTree(raw);
      } catch (Exception e) {
        parsed = TextNode.valueOf(raw);
      }
      if (driftMonitor != null) {
        try { driftMonitor.onSuccess(c, parsed); } catch (RuntimeException ignored) {}
      }
      return new CallResult(parsed, entity.getHeaders());
    } catch (WebClientResponseException e) {
      int status = e.getStatusCode().value();
      if (driftMonitor != null) {
        try { driftMonitor.onFailure(c); } catch (RuntimeException ignored) {}
      }
      outbound.result(id, dispatched ? "connector" : "connector-token", verb, uri, status,
          OutboundLog.challenge(e.getHeaders()), started, OutboundLog.statusReason(status));
      String advice = switch (e.getStatusCode().value()) {
        case 301, 302, 303, 307, 308 -> "use the final API URL and verify the credential";
        case 401 -> "check the authorization scheme and replace expired credentials";
        case 403 -> "check token scopes and the account's permissions";
        case 404 -> "check the endpoint URL and API version";
        case 429 -> "the provider rate limit was reached";
        default -> "check the configured endpoint and request payload";
      };
      String detail = providerDetail(e, credentials);
      throw new IllegalArgumentException("Provider returned HTTP " + e.getStatusCode().value() + ". " + advice
        + (detail.isEmpty() ? "" : " Provider response: " + detail));
    } catch (IllegalArgumentException e) {
      if (dispatched) outbound.result(id, "connector", verb, uri, 0, "none", started, OutboundLog.failure(e));
      else outbound.rejected("connector", "connector_credential", e);
      throw e;
    } catch (Exception e) {
      outbound.result(id, dispatched ? "connector" : "connector-token", verb, uri, 0, "none", started, OutboundLog.failure(e));
      throw new IllegalArgumentException("Provider request failed (" + OutboundLog.failure(e) + ")");
    }
  }

  private URI checkedTarget(ObjectNode config, String path) {
    try {
      if (!config.path("enabled").asBoolean()) throw new IllegalArgumentException("Connection is disabled");
      return target(config, path);
    } catch (RuntimeException error) {
      outbound.rejected("connector", "connector_destination", error);
      throw error;
    }
  }

  private String redact(String text, String secret) {
    String quoted = TextNode.valueOf(secret).toString();
    return text.replace(secret, "REDACTED").replace(quoted.substring(1, quoted.length() - 1), "REDACTED");
  }

  /**
   * Provider error detail for a failed call: the provider's response body
   * (e.g. Atlassian's {@code errorMessages}), redacted of any credential
   * material and truncated, so the real provider message survives in
   * {@code lastError} instead of being discarded. Returns "" when the
   * provider sent no body.
   */
  private String providerDetail(WebClientResponseException e, HttpHeaders credentials) {
    String body = e.getResponseBodyAsString();
    if (body == null || body.isBlank()) return "";
    String detail = body;
    if (credentials != null) {
      for (var header : credentials.entrySet()) for (String value : header.getValue()) {
        if (value.isBlank()) continue;
        detail = redact(detail, value);
        if (value.matches("(?i)^(Bearer|Basic) .+")) detail = redact(detail, value.substring(value.indexOf(' ') + 1));
      }
    }
    detail = detail.replaceAll("\\s+", " ").trim();
    return detail.length() > 500 ? detail.substring(0, 500) : detail;
  }

  public Map<String,Object> checkWindows(String id) {
    var c=config(id);if(!c.path("authType").asText().equals("WINDOWS"))throw new IllegalArgumentException("Select Windows authentication for this connection first");
    target(c,"");if(windows==null)throw new IllegalArgumentException("Windows authentication transport is unavailable");return windows.check(c);
  }

  public Flux<String> stream(ObjectNode c, String path, JsonNode payload) {
    if(c.path("authType").asText().equals("WINDOWS"))throw new IllegalArgumentException("Streaming is not supported with Windows authentication; use a JSON request or an approved API token gateway");
    var uri = checkedTarget(c, path);
    String id = ApiRequestLog.requestId();
    var credentials = new HttpHeaders();
    try {
      auth(c, credentials);
    } catch (RuntimeException error) {
      outbound.rejected("connector-stream", "connector_credential", error);
      throw error;
    }
    long started = System.nanoTime();
    outbound.start("connector-stream", "POST", uri, OutboundLog.scheme(credentials.getFirst(HttpHeaders.AUTHORIZATION)),
        OutboundLog.hasCredentialHeader(credentials), !credentials.isEmpty(), false);
    return client(c).post().uri(uri).headers(h -> h.addAll(credentials))
      .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
      .bodyValue(payload.toString()).exchangeToFlux(response -> {
        int status = response.statusCode().value();
        outbound.result(id, "connector-stream", "POST", uri, status,
            OutboundLog.challenge(response.headers().asHttpHeaders()), started, OutboundLog.statusReason(status));
        return status >= 300
          ? response.releaseBody().thenMany(Flux.error(new IllegalArgumentException("Provider returned HTTP " + status + " · Request ID " + id)))
          : response.bodyToFlux(String.class);
      }).timeout(Duration.ofSeconds(60))
      .doOnError(error -> {
        if (!(error instanceof IllegalArgumentException)) {
          outbound.result(id, "connector-stream", "POST", uri, 0, "none", started, OutboundLog.failure(error));
        }
      });
  }

  public ObjectNode propose(String id, ObjectNode action, String actor) {
    return propose(config(id), id, action, actor);
  }

  /**
   * Executor hook for write approvals bound to personal connections whose API
   * routing differs from the stored base URL (e.g. Jira OAuth 3LO routes via
   * api.atlassian.com/ex/jira/{cloudId}). Implementations re-check ownership,
   * connection state and credential freshness before dispatching the stored
   * action path/body.
   */
  public interface PersonalConnectionExecutor {
    boolean supports(ObjectNode event, ObjectNode config);
    JsonNode execute(ObjectNode event, ObjectNode config, String actor);
  }

  private List<PersonalConnectionExecutor> personalExecutors = List.of();
  private org.springframework.beans.factory.ObjectProvider<PersonalConnectionExecutor> executorProvider;

  // Resolved lazily: JiraService depends on this service, so eager injection
  // would create a circular reference at startup.
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setExecutorProvider(
      org.springframework.beans.factory.ObjectProvider<PersonalConnectionExecutor> provider) {
    this.executorProvider = provider;
  }

  /** Test hook: register executors directly when services are wired by hand. */
  public void setPersonalExecutors(List<PersonalConnectionExecutor> executors) {
    this.personalExecutors = executors == null ? List.of() : executors;
  }

  private List<PersonalConnectionExecutor> personalExecutors() {
    if (!personalExecutors.isEmpty()) return personalExecutors;
    return executorProvider == null ? List.of() : executorProvider.orderedStream().toList();
  }

  public ObjectNode propose(ObjectNode config, String id, ObjectNode action, String actor) {
    String method = action.path("method").asText("POST");
    if (
      !Set.of("POST", "PUT", "PATCH", "DELETE").contains(method)
    ) throw new IllegalArgumentException("Only write actions require approval");
    target(config, action.path("path").asText());
    var event = store.parse("{}");
    event.put("integrationId", id);
    event.put("connectionId", id);
    event.put("connectionRevision", config.path("revision").asInt());
    event.put("owner", actor);
    if (config.path("ownerId").isTextual()) event.put("ownerId", config.path("ownerId").asText());
    event.put("destination", URI.create(config.path("baseUrl").asText()).getHost());
    event.put("payloadFingerprint", fingerprint(action));
    event.put("status", "PENDING");
    event.put("requester", actor);
    event.set("action", action);
    return store.save("events", event, actor);
  }

  private String fingerprint(JsonNode action) {
    try {
      var digest = java.security.MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(action.toString().getBytes(StandardCharsets.UTF_8));
      StringBuilder out = new StringBuilder();
      for (byte value : hash) out.append(String.format("%02x", value));
      return out.toString();
    } catch (Exception e) {
      throw new IllegalArgumentException("Cannot fingerprint approval payload");
    }
  }

  private String credential(ObjectNode c) {
    if (c.path("ownerId").isTextual() && !c.path("ownerId").asText().isBlank()) {
      return vault.getScoped(c.path("ownerId").asText(), c.path("id").asText(), "credential");
    }
    return vault.get(c.path("secretRef").asText());
  }

  private void assertApprovalBinding(ObjectNode event, ObjectNode config) {
    if (config.path("revision").asInt() != event.path("connectionRevision").asInt()) {
      throw new IllegalArgumentException("Connection changed; request a new approval");
    }
    if (event.hasNonNull("payloadFingerprint")
        && !event.path("payloadFingerprint").asText().equals(fingerprint(event.path("action")))) {
      throw new IllegalArgumentException("Approved payload changed; request a new approval");
    }
    if (config.path("ownerId").isTextual()
        && event.hasNonNull("ownerId")
        && !config.path("ownerId").asText().equals(event.path("ownerId").asText())) {
      throw new IllegalArgumentException("Connection owner changed; request a new approval");
    }
    String state = config.path("state").asText("");
    if (!state.isBlank() && com.apiintel.integrations.ConnectionState.BLOCKS_APPROVAL_EXECUTION.contains(state)) {
      throw new IllegalArgumentException("Reconnect required before executing this approval");
    }
  }

  public synchronized ObjectNode approve(String id, String actor) {
    var e = store.get("events", id);
    if (
      !e.path("status").asText().equals("PENDING")
    ) throw new IllegalArgumentException("Approval is no longer pending");
    e.put("status", "APPROVED");
    e.put("approver", actor);
    return store.save("events", e, actor);
  }

  public synchronized Flux<String> executeStream(String id, String actor) {
    var e = store.get("events", id);
    var c = config(e.path("integrationId").asText());
    var action = e.path("action");
    if (
      !c.path("provider").asText().equals("friday") ||
      !action.path("method").asText().equals("POST") ||
      !action
        .path("path")
        .asText()
        .matches("/api/workspaces/[^/]+/signals/[^/]+")
    ) throw new IllegalArgumentException(
      "Streaming execution supports Friday signals only"
    );
    if (
      !e.path("status").asText().equals("APPROVED")
    ) throw new IllegalArgumentException("Explicit approval is required");
    assertApprovalBinding(e, c);
    e.put("status", "EXECUTING");
    final var claimed = store.save("events", e, actor);
    store.audit(actor, "friday:signal", id);
    try {
      return stream(c, action.path("path").asText(), action.path("body"))
        .doOnComplete(() -> finishStream(claimed, "COMPLETED", actor))
        .doOnError(x -> finishStream(claimed, "FAILED", actor))
        .doFinally(signal -> {
          if (signal == reactor.core.publisher.SignalType.CANCEL) finishStream(
            claimed,
            "CANCELLED",
            actor
          );
        });
    } catch (Exception x) {
      finishStream(claimed, "FAILED", actor);
      throw x;
    }
  }

  private void finishStream(ObjectNode event, String status, String actor) {
    event.put("status", status);
    store.save("events", event, actor);
  }

  public synchronized JsonNode execute(String id, String actor) {
    var e = store.get("events", id);
    if (
      !e.path("status").asText().equals("APPROVED")
    ) throw new IllegalArgumentException("Explicit approval is required");
    var c = config(e.path("integrationId").asText());
    assertApprovalBinding(e, c);
    for (var executor : personalExecutors()) {
      if (executor.supports(e, c)) return executor.execute(e, c, actor);
    }
    e.put("status", "EXECUTING");
    e = store.save("events", e, actor);
    try {
      var a = e.path("action");
      var result = call(
        c,
        a.path("method").asText(),
        a.path("path").asText(),
        a.path("body"),
        actor,
        a.path("aiConfiguredRequest").asBoolean() && c.path("aiChatEnabled").asBoolean()
          && a.path("method").asText().equals("POST") && a.path("path").equals(c.path("chatPath"))
      );
      if (
        publisher != null &&
        result instanceof ObjectNode &&
        a.path("path").asText().matches("/repos/[^/]+/[^/]+/pulls")
      ) {
        try {
          publisher.publishEvent(
            new PullRequestCreated((ObjectNode) result, actor)
          );
        } catch (Exception followup) {
          store.audit(actor, "followup:enqueue-failed", id);
        }
      }
      e.put("status", "COMPLETED");
      store.save("events", e, actor);
      return result;
    } catch (Exception x) {
      e.put("status", "FAILED");
      store.save("events", e, actor);
      throw x;
    }
  }
}
