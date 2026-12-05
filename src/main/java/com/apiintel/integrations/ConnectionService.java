package com.apiintel.integrations;

import com.apiintel.audit.AuditService;
import com.apiintel.security.PlatformUserService;
import com.apiintel.security.Vault;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ConnectionService {

  public static final Set<String> PROVIDERS = Set.of(
    "jira", "github", "github-copilot", "copilot", "devin", "stylus", "friday",
    "openai", "anthropic", "azure", "ollama", "custom", "splunk", "confluence"
  );
  /**
   * Canonical connection states (§14). See {@link ConnectionState}: the
   * pre-2.0 four-state model ({@code NOT_CONNECTED}, {@code CONNECTED},
   * {@code RECONNECT_REQUIRED}, {@code ERROR}) could not distinguish an
   * expired credential from a revoked permission from a dead network.
   * Legacy rows still carry the old names; {@link ConnectionState#fromStored}
   * maps them forward on read. This set is what
   * {@code GET /api/connections/providers} reports.
   */
  public static final Set<String> STATES = ConnectionState.ALL;

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private org.springframework.context.ApplicationEventPublisher publisher;

  private final RecordStore store;
  private final Vault vault;
  private final PlatformUserService users;
  private final IntegrationService integrations;
  private final ApprovedHosts approved;
  private final AuditService audit;

  /**
   * Atlassian OAuth verifiers, resolved lazily: {@code JiraService} and
   * {@code ConfluenceService} both depend on this service, so eager
   * injection would create a circular reference at startup.
   */
  private Supplier<com.apiintel.jira.JiraService> jiraVerifierSupplier = () -> null;
  private Supplier<com.apiintel.confluence.ConfluenceService> confluenceVerifierSupplier = () -> null;

  /**
   * Splunk verifier, resolved lazily for the same reason:
   * {@code SplunkService} depends on this service (owner checks +
   * {@code runtimeConfig}), so eager injection would create a circular
   * reference at startup. D9: Splunk verify previously had no live call —
   * it marked the connection CONNECTED with the site host as the identity.
   */
  private Supplier<com.apiintel.splunk.SplunkService> splunkVerifierSupplier = () -> null;

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setAtlassianVerifierProvider(
      org.springframework.beans.factory.ObjectProvider<com.apiintel.jira.JiraService> jira,
      org.springframework.beans.factory.ObjectProvider<com.apiintel.confluence.ConfluenceService> confluence) {
    this.jiraVerifierSupplier = jira::getIfAvailable;
    this.confluenceVerifierSupplier = confluence::getIfAvailable;
  }

  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setSplunkVerifierProvider(
      org.springframework.beans.factory.ObjectProvider<com.apiintel.splunk.SplunkService> splunk) {
    this.splunkVerifierSupplier = splunk::getIfAvailable;
  }

  /** Test hook: wire the Atlassian OAuth verifiers directly when services are built by hand. */
  public void setAtlassianVerifiers(
      com.apiintel.jira.JiraService jira,
      com.apiintel.confluence.ConfluenceService confluence) {
    this.jiraVerifierSupplier = () -> jira;
    this.confluenceVerifierSupplier = () -> confluence;
  }

  /** Test hook: wire the Splunk verifier directly when services are built by hand. */
  public void setSplunkVerifier(com.apiintel.splunk.SplunkService splunk) {
    this.splunkVerifierSupplier = () -> splunk;
  }

  public ConnectionService(
    RecordStore store,
    Vault vault,
    PlatformUserService users,
    IntegrationService integrations,
    ApprovedHosts approved,
    AuditService audit
  ) {
    this.store = store;
    this.vault = vault;
    this.users = users;
    this.integrations = integrations;
    this.approved = approved;
    this.audit = audit;
  }

  public List<ObjectNode> listMine(String username) {
    var owner = users.requireUsername(username);
    String ownerId = String.valueOf(owner.get("id"));
    return store.list("connections").stream()
      .filter(c -> ownerId.equals(c.path("ownerId").asText()))
      .map(this::redact)
      .toList();
  }

  public List<ObjectNode> listDefinitions() {
    return store.list("integrations").stream().map(integrations::publicDefinition).toList();
  }

  public ObjectNode getOwned(String id, String username) {
    var connection = store.get("connections", id);
    assertOwner(connection, username);
    return connection;
  }

  public ObjectNode connect(ObjectNode input, String username) {
    return connectInternal(input, username, "connection:connect");
  }

  /** Reconnect posts the same body as connect plus the row id; audited distinctly. */
  public ObjectNode reconnect(String id, ObjectNode input, String username) {
    input.put("id", id);
    return connectInternal(input, username, "connection:reconnect");
  }

  private ObjectNode connectInternal(ObjectNode input, String username, String auditAction) {
    try {
      return connectBody(input, username, auditAction);
    } catch (RuntimeException e) {
      auditRecord(username, auditAction, input.path("provider").asText(""),
        input.path("id").asText(""), "FAILURE",
        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
      throw e;
    }
  }

  private ObjectNode connectBody(ObjectNode input, String username, String auditAction) {
    var owner = users.requireUsername(username);
    String ownerId = String.valueOf(owner.get("id"));
    ObjectNode connection = input.hasNonNull("id")
      ? getOwned(input.path("id").asText(), username)
      : null;
    String provider = connection == null ? input.path("provider").asText() : connection.path("provider").asText();
    if (!PROVIDERS.contains(provider)) throw new IllegalArgumentException("Unsupported provider");
    if (connection == null) {
      // Dedupe: the Connect form posts no id, which used to insert one row
      // per submit (three duplicate "My Jira" / "Github" rows). When a
      // connection already exists for this owner + provider + site, update
      // that row instead of inserting another one. The dedupe key
      // normalizes github.com to api.github.com, so rows stored under the
      // website host collapse with rows stored under the API host.
      String dedupeHost = normalizedSiteHost(provider, siteHostFromBase(effectiveBaseUrl(input)));
      ObjectNode existing = dedupeHost.isBlank() ? null : findExisting(ownerId, provider, dedupeHost);
      if (existing != null) {
        connection = existing;
        connection.put("verifiedIdentity", "");
        connection.put("lastError", "");
      } else {
        connection = store.parse("{}");
        connection.put("ownerId", ownerId);
        connection.put("owner", username);
        connection.put("provider", provider);
        connection.put("state", "NOT_CONFIGURED");
        connection.put("enabled", true);
        connection.putArray("allowedRoles").add("ADMIN").add("DEVELOPER").add("TESTER");
      }
    }
    if (input.hasNonNull("definitionId")) {
      var definition = store.get("integrations", input.path("definitionId").asText());
      connection.put("definitionId", definition.path("id").asText());
      mergeDefinition(connection, definition);
    }
    copyIfPresent(input, connection, "name", "baseUrl", "authType", "jiraEmail", "jiraDeployment",
      "headerName", "clientId", "tokenPath", "scope", "organizationId", "workspaceId", "model",
      "tenant", "cloudId", "replayMode", "modelsBaseUrl", "authorizeUrl", "tokenUrl", "resourcesUrl", "apiBase",
      "copilotStream", "pollIntervalMs", "maxPolls", "oauthApp",
      "chatPath", "aiChatEnabled", "aiMethod", "aiBodyFormat", "aiProbePath", "aiResponseFormat", "aiResponsePointer",
      "aiRequiresApproval", "testGenerationEnabled", "aiRequestTemplate",
      "deployment", "splunkApp", "splunkOwner", "defaultTimezone", "webUrl", "apiVersion",
      "correlationPath", "environmentId");
    if (input.has("steps") && input.path("steps").isArray()) {
      connection.set("steps", input.path("steps").deepCopy());
    }
    if (input.has("approvedIndexes") && input.path("approvedIndexes").isArray()) {
      connection.set("approvedIndexes", input.path("approvedIndexes").deepCopy());
    }
    for (String objectField : List.of("fieldMappings", "limits")) {
      if (input.has(objectField) && input.path(objectField).isObject()) {
        connection.set(objectField, input.path(objectField).deepCopy());
      }
    }
    if (input.has("captureIds") && input.path("captureIds").isArray()) {
      connection.set("captureIds", input.path("captureIds").deepCopy());
    }
    if (input.hasNonNull("clientSecret")) {
      input.put("pendingClientSecret", input.path("clientSecret").asText());
    }
    if (input.has("aiHeaders") && input.path("aiHeaders").isObject()) {
      connection.set("aiHeaders", input.path("aiHeaders"));
    }
    if (input.has("eventSignals") && input.path("eventSignals").isObject()) {
      connection.set("eventSignals", input.path("eventSignals"));
    }
    String name = connection.path("name").asText();
    if (name.isBlank()) connection.put("name", provider + " · " + username);
    String baseUrl = connection.path("baseUrl").asText();
    if (baseUrl.isBlank()) throw new IllegalArgumentException("Enter the provider base URL");
    normalizeGithub(connection);
    connection.put("siteHost", siteHostFromBase(connection.path("baseUrl").asText()));
    // ADR-01 (F-SEC-01): connecting NEVER approves the host. A private base
    // URL is rejected later, at verify()/call time, by
    // ApprovedHosts.validateConnectorBase unless an administrator approved
    // it first via POST /api/admin/private-hosts.
    String credential = input.path("credential").asText("");
    connection = store.save("connections", connection, username);
    if (!credential.isBlank()) {
      vault.putScoped(ownerId, connection.path("id").asText(), "credential", credential);
      connection.put("secretRef", "scoped:credential");
      connection.put("hasCredential", true);
      connection = store.save("connections", connection, username);
    }
    String clientSecret = input.path("pendingClientSecret").asText("");
    if (!clientSecret.isBlank()) {
      vault.putScoped(ownerId, connection.path("id").asText(), "client_secret", clientSecret);
      connection.put("hasClientSecret", true);
      connection = store.save("connections", connection, username);
    }
    if (!connection.path("hasCredential").asBoolean() && !"NONE".equals(connection.path("authType").asText("NONE"))) {
      connection.put("state", "NOT_CONFIGURED");
      connection.put("verifiedIdentity", "");
      connection.put("lastError", "");
      var saved = redact(store.save("connections", connection, username));
      auditRecord(username, auditAction, provider, connection.path("id").asText(),
        "FAILURE", "No credential stored for this connection");
      return saved;
    }
    var verified = verify(connection.path("id").asText(), username, false);
    boolean connected = "CONNECTED".equals(verified.path("state").asText());
    auditRecord(username, auditAction, provider, connection.path("id").asText(),
      connected ? "SUCCESS" : "FAILURE",
      connected ? "Connection verified" : verified.path("lastError").asText("Connection failed"));
    return verified;
  }

  public ObjectNode verify(String id, String username, boolean syntheticAiAllowed) {
    var connection = getOwned(id, username);
    String provider = connection.path("provider").asText();
    String outcome = "SUCCESS";
    String reason = "Connection verified";
    try {
      connection = healStoredGithub(connection, username);
      var runtime = runtimeConfig(connection);
      String identity = "";
      String verifiedScopes = null;
      switch (provider) {
        case "jira" -> {
          // D1: OAuth connections verify through the provider runtime
          // (fresh token + api.atlassian.com route + Authorization header).
          // The old path sent an unauthenticated GET to the site URL, so a
          // healthy OAuth connection always came back RECONNECT_REQUIRED.
          var jiraVerifier = jiraVerifierSupplier.get();
          if (jiraVerifier != null && jiraVerifier.oauth(connection)) {
            var profile = jiraVerifier.verifyIdentity(connection, username);
            identity = profile.path("displayName").asText(profile.path("accountId").asText("jira-user"));
          } else {
            var profile = integrations.call(runtime, "GET", jiraApi(runtime) + "/myself", null, username);
            identity = profile.path("displayName").asText(profile.path("accountId").asText("jira-user"));
          }
        }
        case "github" -> {
          var result = integrations.callWithHeaders(runtime, "GET", "/user", null, username);
          var profile = result.body();
          identity = profile.path("login").asText("github-user");
          String scopes = result.headers().getFirst("x-oauth-scopes");
          if (scopes != null && !scopes.isBlank()) verifiedScopes = scopes.trim();
        }
        case "confluence" -> {
          // D1, same as Jira above: OAuth goes through the provider runtime.
          var confluenceVerifier = confluenceVerifierSupplier.get();
          if (confluenceVerifier != null && confluenceVerifier.oauth(connection)) {
            var profile = confluenceVerifier.verifyIdentity(connection, username);
            identity = profile.path("displayName").asText(profile.path("email").asText("confluence-user"));
          } else {
            var profile = integrations.call(runtime, "GET", "/rest/api/user/current", null, username);
            identity = profile.path("displayName").asText(profile.path("email").asText("confluence-user"));
          }
        }
        case "splunk" -> {
          // D9: Splunk verify used to mark CONNECTED with the site host as
          // the identity without any live call, so a saved-but-broken Splunk
          // configuration showed a green badge in Connection Studio while
          // Health correctly reported it not_testable. The probe is a real
          // GET /services/server/info (via SplunkService.detectVersion,
          // which already performs it for report runs) — a 401 surfaces as
          // SPLUNK_AUTH and classifies to SESSION_EXPIRED below, a bad
          // host to NETWORK_UNAVAILABLE. Without a Splunk verifier wired
          // (hand-built services in tests), fall back to the old
          // no-live-call behaviour rather than failing the verify.
          var splunkVerifier = splunkVerifierSupplier.get();
          if (splunkVerifier != null) {
            var info = splunkVerifier.detectVersion(connection);
            String version = info.path("version").asText("").trim();
            identity = version.isBlank() ? "Splunk" : "Splunk " + version;
            String apiVersion = info.path("apiVersion").asText("");
            if (!apiVersion.isBlank()) connection.put("apiVersion", apiVersion);
          } else {
            identity = runtime.path("siteHost").asText(provider);
          }
        }
        case "github-copilot", "copilot", "devin", "stylus", "friday", "openai", "anthropic", "azure", "ollama", "custom" -> {
          if (runtime.path("aiChatEnabled").asBoolean() || Set.of("openai", "anthropic", "azure", "ollama", "friday").contains(provider)) {
            if (runtime.path("aiProbePath").asText().isBlank()
                && !AiEndpointSettings.method(runtime).equals("GET")
                && !syntheticAiAllowed
                && runtime.path("aiChatEnabled").asBoolean()) {
              throw new IllegalArgumentException("Confirm a synthetic probe or configure aiProbePath before verifying AI access");
            }
            if (runtime.path("aiChatEnabled").asBoolean() || runtime.has("aiMethod")) {
              integrations.testAi(runtime, username);
              identity = runtime.path("siteHost").asText(provider);
            } else if (provider.equals("friday")) {
              integrations.call(runtime, "GET", "/api/workspaces", null, username);
              identity = "friday";
            } else {
              identity = runtime.path("siteHost").asText(provider);
            }
          } else {
            identity = runtime.path("siteHost").asText(provider);
          }
        }
        default -> identity = runtime.path("siteHost").asText(provider);
      }
      connection.put("state", "CONNECTED");
      connection.put("verifiedIdentity", identity);
      if (verifiedScopes != null) connection.put("verifiedScopes", verifiedScopes);
      connection.put("lastError", "");
      connection.put("enabled", true);
    } catch (IllegalArgumentException e) {
      String message = e.getMessage() == null ? "Connection failed" : e.getMessage();
      // §14: classify the failure instead of the old 401-vs-everything-else
      // split. A 401/expired credential is SESSION_EXPIRED (re-auth fixes
      // it); a 403 is PERMISSION_DENIED; a 429 is RATE_LIMITED; an
      // unreachable host is NETWORK_UNAVAILABLE; anything else is ERROR.
      connection.put("state", ConnectionState.classifyFailure(message).name());
      connection.put("lastError", message);
      connection.put("verifiedIdentity", "");
      connection.put("verifiedScopes", "");
      outcome = "FAILURE";
      reason = message;
    } catch (RuntimeException e) {
      // verify() never throws out without persisting state + lastError:
      // anything that is not a provider error (store, guard, coding error)
      // is recorded as ERROR instead of leaving a stale state behind.
      // Provider failures that arrive as RuntimeExceptions (Splunk probe
      // SPLUNK_AUTH, refresh failures) are classified the same way, so a
      // Splunk 401 is SESSION_EXPIRED, not a generic ERROR.
      String message = e.getMessage() == null || e.getMessage().isBlank()
        ? "Verification failed (" + e.getClass().getSimpleName() + ")"
        : "Verification failed: " + e.getMessage();
      connection.put("state", ConnectionState.classifyFailure(message).name());
      connection.put("lastError", message);
      connection.put("verifiedIdentity", "");
      connection.put("verifiedScopes", "");
      outcome = "FAILURE";
      reason = message;
    }
    connection.put("lastTestedAt", Instant.now().toString());
    connection.put("lastTestedStatus", connection.path("state").asText());
    // The verification call may update the record itself (drift counters),
    // so merge the state fields onto the current revision before saving.
    try {
      var current = store.get("connections", id);
      for (String f : List.of("state", "verifiedIdentity", "lastError", "enabled",
          "lastTestedAt", "lastTestedStatus", "verifiedScopes", "apiVersion")) {
        if (connection.has(f)) current.set(f, connection.get(f));
      }
      connection = current;
    } catch (RuntimeException ignored) {
    }
    var saved = redact(store.save("connections", connection, username));
    auditRecord(username, "connection:test", provider, id, outcome, reason);
    return saved;
  }

  public ObjectNode disconnect(String id, String username) {
    var connection = getOwned(id, username);
    vault.deleteConnection(connection.path("ownerId").asText(), connection.path("id").asText());
    invalidatePending(connection, username);
    if (publisher != null) {
      try {
        publisher.publishEvent(new com.apiintel.studio.StudioService.ConnectionDisconnectedEvent(
          connection.path("id").asText(), connection.path("ownerId").asText(), username));
      } catch (RuntimeException ignored) {
      }
    }
    connection.put("state", "DISABLED");
    connection.put("verifiedIdentity", "");
    connection.put("hasCredential", false);
    connection.put("hasSession", false);
    connection.put("lastError", "");
    connection.put("secretRef", "");
    connection.put("enabled", false);
    store.audit(username, "connection:disconnect", id);
    auditRecord(username, "connection:disconnect", connection.path("provider").asText(), id,
      "SUCCESS", "Connection disconnected");
    return redact(store.save("connections", connection, username));
  }

  /**
   * Hard delete: removes the connection row and every vault secret scoped
   * to it. DELETE /{id} stays a disconnect (credential cleared, row kept).
   */
  public ObjectNode deleteConnection(String id, String username) {
    var connection = getOwned(id, username);
    String provider = connection.path("provider").asText();
    hardDeleteRow(connection, username);
    auditRecord(username, "connection:delete", provider, id, "SUCCESS", "Connection deleted");
    var out = store.parse("{}");
    out.put("deleted", id);
    return out;
  }

  /**
   * Removes duplicate connections for the caller: groups by provider +
   * site, keeps the newest CONNECTED row (else the newest row) per group
   * and hard-deletes the rest. Rows without a site are never grouped.
   * Kept GitHub rows are healed to the API host/auth in the same pass.
   */
  public ObjectNode dedupeMine(String username) {
    var owner = users.requireUsername(username);
    String ownerId = String.valueOf(owner.get("id"));
    Map<String, List<ObjectNode>> groups = new LinkedHashMap<>();
    for (var c : store.list("connections")) {
      if (!ownerId.equals(c.path("ownerId").asText())) continue;
      String provider = c.path("provider").asText();
      String host = normalizedSiteHost(provider,
        c.path("siteHost").asText("").isBlank()
          ? siteHostFromBase(c.path("baseUrl").asText(""))
          : c.path("siteHost").asText(""));
      if (host.isBlank()) continue;
      groups.computeIfAbsent(provider + "\n" + host, k -> new ArrayList<>()).add(c);
    }
    var removed = new ArrayList<String>();
    var kept = new ArrayList<String>();
    for (var rows : groups.values()) {
      rows.sort((a, b) -> {
        int sa = "CONNECTED".equals(a.path("state").asText()) ? 0 : 1;
        int sb = "CONNECTED".equals(b.path("state").asText()) ? 0 : 1;
        if (sa != sb) return Integer.compare(sa, sb);
        int byTime = b.path("updatedAt").asText("").compareTo(a.path("updatedAt").asText(""));
        return byTime != 0 ? byTime : Integer.compare(b.path("revision").asInt(0), a.path("revision").asInt(0));
      });
      var keep = rows.get(0);
      kept.add(keep.path("id").asText());
      healStoredGithub(keep, username);
      for (int i = 1; i < rows.size(); i++) {
        var duplicate = rows.get(i);
        String dupId = duplicate.path("id").asText();
        hardDeleteRow(duplicate, username);
        removed.add(dupId);
        auditRecord(username, "connection:dedupe", duplicate.path("provider").asText(), dupId,
          "SUCCESS", "Removed duplicate of " + keep.path("id").asText());
      }
    }
    var out = store.parse("{}");
    var removedArray = out.putArray("removed");
    removed.forEach(removedArray::add);
    var keptArray = out.putArray("kept");
    kept.forEach(keptArray::add);
    return out;
  }

  public ObjectNode runtimeConfig(ObjectNode connection) {
    boolean usable = connection.path("hasCredential").asBoolean()
      || ConnectionState.USABLE_FOR_CALLS.contains(connection.path("state").asText())
      || "NONE".equals(connection.path("authType").asText("NONE"));
    if (!usable) {
      throw new IllegalArgumentException("Connect your own account before using this provider");
    }
    var runtime = connection.deepCopy();
    runtime.put("personal", true);
    if (!runtime.hasNonNull("authType")) runtime.put("authType", "BEARER");
    runtime.put("enabled", true);
    return runtime;
  }

  public ObjectNode resolve(String id, String username) {
    try {
      var connection = getOwned(id, username);
      return runtimeConfig(connection);
    } catch (ResponseStatusException e) {
      if (e.getStatusCode() != HttpStatus.NOT_FOUND) throw e;
      integrations.authorize(id);
      return integrations.config(id);
    } catch (IllegalArgumentException e) {
      if (e.getMessage() != null && e.getMessage().contains("User not found")) throw e;
      integrations.authorize(id);
      return integrations.config(id);
    }
  }

  public ObjectNode redact(ObjectNode connection) {
    var view = connection.deepCopy();
    view.remove(List.of("credential", "password", "token", "clientSecret", "cookieJar", "sessionState"));
    view.put("hasCredential", !vault.getScoped(
      connection.path("ownerId").asText(),
      connection.path("id").asText(),
      "credential"
    ).isBlank() || connection.path("hasCredential").asBoolean());
    view.put("hasSession", !vault.getScoped(
      connection.path("ownerId").asText(),
      connection.path("id").asText(),
      "session"
    ).isBlank() || connection.path("hasSession").asBoolean());
    return view;
  }

  public void assertOwner(ObjectNode connection, String username) {
    var owner = users.requireUsername(username);
    if (!String.valueOf(owner.get("id")).equals(connection.path("ownerId").asText())) {
      throw new AccessDeniedException("This connection belongs to another user");
    }
  }

  /**
   * Marks a connection SESSION_EXPIRED: the credential/session is no longer
   * accepted (401, refresh failure, token expiry). The scheduler treats this
   * as a pause-for-reauth condition (see {@code SessionManager}), never as
   * a failure — the owner reconnects and resumes the paused work.
   */
  public void markSessionExpired(String id, String username, String message) {
    var connection = getOwned(id, username);
    connection.put("state", "SESSION_EXPIRED");
    connection.put("lastError", message);
    store.save("connections", connection, username);
  }

  /** Marks a connection PERMISSION_DENIED: the credential works (403). */
  public void markPermissionDenied(String id, String username, String message) {
    var connection = getOwned(id, username);
    connection.put("state", "PERMISSION_DENIED");
    connection.put("lastError", message);
    store.save("connections", connection, username);
  }

  /**
   * Legacy alias for {@link #markSessionExpired}: every pre-2.0 caller
   * (replay, discovery, report runs) used this name for the expired-
   * credential path, and the old state it wrote was RECONNECT_REQUIRED.
   * Kept so those callers keep compiling; new code calls
   * {@code markSessionExpired} (or {@code markPermissionDenied} for 403)
   * directly.
   *
   * @deprecated Use {@link #markSessionExpired(String, String, String)}.
   */
  @Deprecated
  public void markReconnect(String id, String username, String message) {
    markSessionExpired(id, username, message);
  }

  private void hardDeleteRow(ObjectNode connection, String username) {
    String ownerId = connection.path("ownerId").asText("");
    String id = connection.path("id").asText("");
    if (!ownerId.isBlank() && !id.isBlank()) {
      vault.deleteConnection(ownerId, id);
    }
    invalidatePending(connection, username);
    store.delete("connections", id, username);
  }

  private void invalidatePending(ObjectNode connection, String username) {
    String id = connection.path("id").asText();
    for (var event : store.list("events")) {
      if (!id.equals(event.path("integrationId").asText()) && !id.equals(event.path("connectionId").asText())) continue;
      String status = event.path("status").asText();
      if (Set.of("PENDING", "APPROVED").contains(status)) {
        event.put("status", "CANCELLED");
        event.put("cancelReason", "Connection disconnected");
        store.save("events", event, username);
      }
    }
  }

  /**
   * Per-user audit via AuditService (implemented by the audit worker).
   * The null guard keeps this service usable in tests that wire it by hand
   * without an audit bean; production wiring always provides one. Auditing
   * must never break the connection operation itself, so audit failures are
   * swallowed. Reason never contains credentials or tokens.
   */
  private void auditRecord(String actor, String action, String provider, String connectionId, String outcome, String reason) {
    if (audit == null) return;
    try {
      audit.record(actor, action, provider, connectionId, outcome, reason == null ? "" : reason);
    } catch (RuntimeException ignored) {
    }
  }

  /**
   * GitHub REST API normalization. The API lives at https://api.github.com;
   * https://github.com is the website (GET /user there is a 302 to the
   * login page, which verify records as ERROR). Classic PATs authenticate
   * as {@code Authorization: Bearer <token>}; API_KEY sends the PAT as an
   * {@code X-API-Key} header that GitHub ignores. Enterprise hosts are
   * left untouched — only github.com is rewritten.
   */
  private void normalizeGithub(ObjectNode connection) {
    if (!"github".equals(connection.path("provider").asText())) return;
    String host = siteHostFromBase(connection.path("baseUrl").asText(""));
    if ("github.com".equals(host) || host.endsWith(".github.com")) {
      connection.put("baseUrl", "https://api.github.com");
    }
    if ("API_KEY".equals(connection.path("authType").asText(""))) {
      connection.put("authType", "BEARER");
    }
    connection.put("siteHost", siteHostFromBase(connection.path("baseUrl").asText("")));
  }

  /**
   * Heals an already-stored GitHub row: github.com is the website, not the
   * API, and API_KEY sends the PAT in a header GitHub ignores. Rows saved
   * before the fix are corrected on the next verify (and on connect), so
   * the user never has to retype the connection.
   */
  private ObjectNode healStoredGithub(ObjectNode connection, String username) {
    if (!"github".equals(connection.path("provider").asText())) return connection;
    String beforeBase = connection.path("baseUrl").asText("");
    String beforeAuth = connection.path("authType").asText("");
    String beforeHost = connection.path("siteHost").asText("");
    normalizeGithub(connection);
    if (beforeBase.equals(connection.path("baseUrl").asText(""))
        && beforeAuth.equals(connection.path("authType").asText(""))
        && beforeHost.equals(connection.path("siteHost").asText(""))) {
      return connection;
    }
    return store.save("connections", connection, username);
  }

  /** Newest connection for the same owner + provider + site, or null. */
  private ObjectNode findExisting(String ownerId, String provider, String dedupeHost) {
    return store.list("connections").stream()
      .filter(c -> ownerId.equals(c.path("ownerId").asText()))
      .filter(c -> provider.equals(c.path("provider").asText()))
      .filter(c -> dedupeHost.equals(normalizedSiteHost(provider,
        c.path("siteHost").asText("").isBlank()
          ? siteHostFromBase(c.path("baseUrl").asText(""))
          : c.path("siteHost").asText(""))))
      .max((a, b) -> {
        int byTime = a.path("updatedAt").asText("").compareTo(b.path("updatedAt").asText(""));
        return byTime != 0 ? byTime : Integer.compare(a.path("revision").asInt(0), b.path("revision").asInt(0));
      })
      .orElse(null);
  }

  /** Base URL the connect input would resolve to (input wins over the definition). */
  private String effectiveBaseUrl(ObjectNode input) {
    if (input.hasNonNull("baseUrl")) return input.path("baseUrl").asText("");
    if (input.hasNonNull("definitionId")) {
      try {
        return store.get("integrations", input.path("definitionId").asText()).path("baseUrl").asText("");
      } catch (RuntimeException ignored) {
        return "";
      }
    }
    return "";
  }

  private static String siteHostFromBase(String baseUrl) {
    if (baseUrl == null || baseUrl.isBlank()) return "";
    try {
      URI uri = URI.create(baseUrl.trim());
      return uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    } catch (IllegalArgumentException e) {
      return "";
    }
  }

  /** Dedupe-key host: github.com rows and api.github.com rows are the same connection. */
  private static String normalizedSiteHost(String provider, String siteHost) {
    String host = siteHost == null ? "" : siteHost.trim().toLowerCase(Locale.ROOT);
    if ("github".equals(provider) && ("github.com".equals(host) || host.endsWith(".github.com"))) {
      return "api.github.com";
    }
    return host;
  }

  private void mergeDefinition(ObjectNode connection, ObjectNode definition) {
    for (String field : List.of(
      "provider", "baseUrl", "authType", "headerName", "jiraDeployment", "clientId", "tokenPath",
      "scope", "organizationId", "workspaceId", "model", "chatPath", "aiChatEnabled", "aiMethod",
      "aiBodyFormat", "aiProbePath", "aiResponseFormat", "aiResponsePointer", "aiRequiresApproval",
      "testGenerationEnabled", "aiRequestTemplate"
    )) {
      if (definition.has(field) && !definition.path(field).isMissingNode()) {
        connection.set(field, definition.get(field).deepCopy());
      }
    }
    if (definition.has("aiHeaders")) connection.set("aiHeaders", definition.path("aiHeaders").deepCopy());
    if (definition.has("eventSignals")) connection.set("eventSignals", definition.path("eventSignals").deepCopy());
    if (connection.path("name").asText().isBlank()) {
      connection.put("name", definition.path("name").asText(definition.path("provider").asText()) + " (personal)");
    }
  }

  private void copyIfPresent(ObjectNode input, ObjectNode target, String... fields) {
    for (String field : fields) {
      if (input.has(field) && !input.path(field).isNull()) target.set(field, input.get(field).deepCopy());
    }
  }

  private String jiraApi(ObjectNode config) {
    return config.path("jiraDeployment").asText().equals("data-center") ? "/rest/api/2" : "/rest/api/3";
  }
}
