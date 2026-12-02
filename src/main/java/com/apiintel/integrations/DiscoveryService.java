package com.apiintel.integrations;

import com.apiintel.policy.PolicyService;
import com.apiintel.security.CaptureSanitizer;
import com.apiintel.security.Vault;
import com.apiintel.store.RecordStore;
import com.apiintel.studio.BrowserSessionLimits;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Service;

@Service
public class DiscoveryService {

  public static final int MAX_CAPTURES = 200;
  public static final int MAX_BODY = 200_000;

  private final RecordStore store;
  private final Vault vault;
  private final ConnectionService connections;
  private final ApprovedHosts approved;
  private final Map<String, AtomicBoolean> cancelled = new ConcurrentHashMap<>();
  private CaptureTransport transport = new PlaywrightCaptureTransport();

  /**
   * Policy modes (§55). Optional injection following the transport pattern
   * above: when Spring does not supply one, the permissive default means
   * no modes are active and behaviour is unchanged.
   */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private PolicyService policies = PolicyService.permissive();

  public void policies(PolicyService policies) {
    this.policies = policies;
  }

  /**
   * Concurrency bounds (D8). Optional injection following the policy
   * pattern: when Spring does not supply one, the defaults bound
   * discovery sessions per user and browsers globally. See
   * {@link BrowserSessionLimits}.
   */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private BrowserSessionLimits limits = BrowserSessionLimits.defaults();

  public void limits(BrowserSessionLimits limits) {
    this.limits = limits;
  }

  public DiscoveryService(
    RecordStore store,
    Vault vault,
    ConnectionService connections,
    ApprovedHosts approved
  ) {
    this.store = store;
    this.vault = vault;
    this.connections = connections;
    this.approved = approved;
  }

  public void transport(CaptureTransport transport) {
    this.transport = transport;
  }

  public ObjectNode start(ObjectNode input, String username) {
    // Policy mode (§55): discovery recording is browser automation — refuse
    // before any session is created or browser launched.
    policies.requireBrowserAutomationAllowed();
    // Concurrency bound (D8): fail fast with 429 when the user already has
    // the maximum discovery sessions or browsers running — before any
    // session row is created or browser launched. Released in finally
    // (nested so a failure acquiring the browser slot still releases the
    // discovery slot).
    limits.acquireDiscovery(username);
    try {
      limits.acquireBrowser(username);
      try {
        return startAcquired(input, username);
      } finally {
        limits.releaseBrowser(username);
      }
    } finally {
      limits.releaseDiscovery(username);
    }
  }

  private ObjectNode startAcquired(ObjectNode input, String username) {
    String connectionId = input.path("connectionId").asText();
    var connection = connections.getOwned(connectionId, username);
    String targetUrl = input.path("url").asText().trim();
    if (targetUrl.isBlank()) throw new IllegalArgumentException("Enter a discovery URL");
    URI uri = approveNavigation(targetUrl, connection);
    boolean interactive = input.path("interactive").asBoolean(false);
    var session = store.parse("{}");
    session.put("owner", username);
    session.put("ownerId", connection.path("ownerId").asText());
    session.put("connectionId", connectionId);
    session.put("connectionRevision", connection.path("revision").asInt());
    session.put("url", uri.toString());
    session.put("interactive", interactive);
    session.put("status", "RUNNING");
    session.put("startedAt", Instant.now().toString());
    session.putArray("captures");
    session = store.save("discovery-sessions", session, username);
    final String sessionId = session.path("id").asText();
    cancelled.put(sessionId, new AtomicBoolean(false));
    try {
      var result = transport.capture(
        uri.toString(),
        interactive,
        () -> cancelled.getOrDefault(sessionId, new AtomicBoolean()).get(),
        this::approveSubrequest
      );
      ArrayNode captures = session.putArray("captures");
      int count = 0;
      for (ObjectNode capture : result.captures()) {
        if (count++ >= MAX_CAPTURES) break;
        // Persistence boundary (D2): the raw body/cookie are encrypted into
        // the vault at capture time and the session row keeps only vault
        // references plus a scrubbed preview — never raw secrets.
        captures.add(CaptureSanitizer.storeCapture(
          capture, vault,
          connection.path("ownerId").asText(), connectionId));
      }
      if (result.sessionState() != null && !result.sessionState().isBlank()) {
        vault.putScoped(
          connection.path("ownerId").asText(),
          connectionId,
          "session",
          result.sessionState()
        );
        connection.put("hasSession", true);
        store.save("connections", connection, username);
      }
      session.put("status", "COMPLETED");
      session.put("completedAt", Instant.now().toString());
      session.put("browserUsed", result.browserUsed());
    } catch (DiscoveryReconnectException e) {
      session.put("status", "RECONNECT_REQUIRED");
      session.put("error", e.getMessage());
      connections.markReconnect(connectionId, username, e.getMessage());
    } catch (Exception e) {
      session.put("status", "ERROR");
      session.put("error", e.getMessage() == null ? "Discovery failed" : e.getMessage());
    } finally {
      cancelled.remove(sessionId);
    }
    return store.save("discovery-sessions", session, username);
  }

  public ObjectNode cancel(String sessionId, String username) {
    var session = store.get("discovery-sessions", sessionId);
    if (!username.equals(session.path("owner").asText())) {
      throw new org.springframework.security.access.AccessDeniedException("Discovery session belongs to another user");
    }
    cancelled.computeIfAbsent(sessionId, id -> new AtomicBoolean()).set(true);
    session.put("status", "CANCELLED");
    return store.save("discovery-sessions", session, username);
  }

  public ObjectNode saveSelected(String sessionId, ObjectNode input, String username) {
    var session = store.get("discovery-sessions", sessionId);
    if (!username.equals(session.path("owner").asText())) {
      throw new org.springframework.security.access.AccessDeniedException("Discovery session belongs to another user");
    }
    var connection = connections.getOwned(session.path("connectionId").asText(), username);
    var selected = input.path("indexes");
    if (!selected.isArray() || selected.isEmpty()) throw new IllegalArgumentException("Select at least one captured request");
    var saved = store.parse("{}").putArray("saved");
    for (JsonNode indexNode : selected) {
      int index = indexNode.asInt(-1);
      var captures = session.path("captures");
      if (index < 0 || index >= captures.size()) throw new IllegalArgumentException("Invalid capture index");
      var capture = (ObjectNode) captures.get(index);
      var record = capture.deepCopy();
      record.put("owner", username);
      record.put("ownerId", connection.path("ownerId").asText());
      record.put("connectionId", connection.path("id").asText());
      record.put("connectionRevision", connection.path("revision").asInt());
      record.put("discoverySessionId", sessionId);
      record.put("idempotent", Set.of("GET", "HEAD", "OPTIONS").contains(record.path("method").asText()));
      // Captures stored by storeCapture() already carry vault references
      // (bodyRef/cookieRef) — copy them onto the saved record so replay can
      // address the exact body/cookies for this capture (D3 direction).
      // Pre-fix session rows still carry sensitiveBody/cookieHeader: vault
      // them here exactly as before, for backward compatibility.
      if (capture.hasNonNull("bodyRef")) {
        record.put("bodyRef", capture.path("bodyRef").asText());
        record.put("bodyStored", true);
      } else if (capture.hasNonNull("sensitiveBody")) {
        vault.putScoped(
          connection.path("ownerId").asText(),
          connection.path("id").asText(),
          "capture-body-" + UUID.randomUUID(),
          capture.path("sensitiveBody").asText()
        );
        record.put("bodyStored", true);
      }
      if (capture.hasNonNull("cookieRef")) {
        record.put("cookieRef", capture.path("cookieRef").asText());
        record.put("hasCookies", true);
      } else if (capture.hasNonNull("cookieHeader")) {
        // D3: the cookie vault key must be unique per saved record, like
        // the body key above. The old per-call index (`capture-cookie-<i>`)
        // overwrote earlier cookies when several captures were saved.
        vault.putScoped(
          connection.path("ownerId").asText(),
          connection.path("id").asText(),
          "capture-cookie-" + UUID.randomUUID(),
          capture.path("cookieHeader").asText()
        );
        record.put("hasCookies", true);
      }
      // Defence in depth: the saved record never carries raw secret fields,
      // even when the session row predates sanitization.
      record = CaptureSanitizer.redactStoredRecord(record);
      saved.add(store.save("captured-requests", record, username));
    }
    var result = store.parse("{}");
    result.set("saved", saved);
    return result;
  }

  public List<ObjectNode> listSaved(String username) {
    return store.list("captured-requests").stream()
      .filter(r -> username.equals(r.path("owner").asText()))
      .map(CaptureSanitizer::redactStoredRecord)
      .toList();
  }

  public ObjectNode getSaved(String id, String username) {
    var record = store.get("captured-requests", id);
    if (!username.equals(record.path("owner").asText())) {
      throw new org.springframework.security.access.AccessDeniedException("Captured request belongs to another user");
    }
    // D18: never return raw secrets to the UI. Pre-fix rows that still hold
    // sensitiveBody/cookieHeader are healed on read — vault the values under
    // the usual capture-* names, store only the references, then return the
    // redacted view. A vault failure must not fail the read: the redacted
    // view is returned either way.
    if (record.hasNonNull("sensitiveBody") || record.hasNonNull("cookieHeader")) {
      try {
        String ownerId = record.path("ownerId").asText();
        String connectionId = record.path("connectionId").asText();
        if (record.hasNonNull("sensitiveBody") && !record.hasNonNull("bodyRef")) {
          String ref = "capture-body-" + UUID.randomUUID();
          vault.putScoped(ownerId, connectionId, ref, record.path("sensitiveBody").asText());
          record.put("bodyRef", ref);
          record.put("bodyStored", true);
        }
        if (record.hasNonNull("cookieHeader") && !record.hasNonNull("cookieRef")) {
          String ref = "capture-cookie-" + UUID.randomUUID();
          vault.putScoped(ownerId, connectionId, ref, record.path("cookieHeader").asText());
          record.put("cookieRef", ref);
          record.put("hasCookies", true);
        }
        record.remove(List.of("sensitiveBody", "cookieHeader", "setCookie"));
        store.save("captured-requests", record, username);
      } catch (RuntimeException ignored) {
        // Fall through to the redacted view below.
      }
    }
    return CaptureSanitizer.redactStoredRecord(record);
  }

  URI approveNavigation(String url, ObjectNode connection) {
    approved.enforce(url, connection);
    return URI.create(url);
  }

  void approveSubrequest(String url) {
    // D14 (chunk 1): the old allows()-only check never verified the
    // destination was safe to fetch. Subrequests now go through the
    // NetworkGuard: an explicitly approved private host is allowed,
    // everything else must be a public URL that passes the guard.
    // Requires chunk 1's ApprovedHosts.checkSubrequest (security chunk,
    // branch feat/enterprise-integration-reliability; carried in this branch).
    approved.checkSubrequest(url);
  }

  public record CaptureResult(List<ObjectNode> captures, String sessionState, boolean browserUsed) {}

  public interface CaptureTransport {
    CaptureResult capture(String url, boolean interactive, java.util.function.BooleanSupplier cancelled, java.util.function.Consumer<String> approveSubrequest) throws Exception;
  }

  public static class DiscoveryReconnectException extends RuntimeException {
    public DiscoveryReconnectException(String message) {
      super(message);
    }
  }
}
