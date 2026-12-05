package com.apiintel.integrations;

import com.apiintel.audit.AuditService;
import com.apiintel.network.NetworkGuard;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Dynamic outbound host policy (ADR-01).
 *
 * <p>Hosts reach the approved set from exactly three sources, none of which
 * is a side effect of connecting:
 * <ul>
 *   <li>operator bootstrap lists ({@code INTEGRATION_HOSTS} /
 *       {@code INTEGRATION_PRIVATE_HOSTS});</li>
 *   <li>an explicit admin-only, audited private-host approval
 *       ({@link #approvePrivateHost}), persisted in the
 *       {@code private-host-approvals} record kind;</li>
 *   <li>two well-known public OAuth token hosts
 *       ({@link #WELL_KNOWN_OAUTH_HOSTS}), fixed provider presets, not user
 *       input.</li>
 * </ul>
 * Saving a connector definition or connecting a personal account NEVER
 * approves its host, and {@link #refresh()} NEVER promotes stored
 * {@code integrations}/{@code connections} rows into the private set — that
 * promotion was the F-SEC-01 SSRF bypass. A private host that is not
 * approved is rejected wherever a call would be made, and the connected
 * peer address is checked on every connection regardless of approval state.
 */
@Component
public class ApprovedHosts {

  /** Record kind holding admin-approved private hosts (one row per host). */
  public static final String APPROVALS_KIND = "private-host-approvals";

  /**
   * Fixed public hosts of the built-in OAuth presets. These are provider
   * constants, not user input, so listing them cannot smuggle an attacker
   * host past the guard; they exist so token refresh keeps working now that
   * {@code OAuthService.start()} no longer approves hosts as a side effect.
   * A custom token host is NOT in this set: it must come from the bootstrap
   * lists or an admin approval.
   */
  public static final Set<String> WELL_KNOWN_OAUTH_HOSTS = Set.of(
    "auth.atlassian.com", "login.microsoftonline.com"
  );

  private final RecordStore store;
  private final NetworkGuard guard;
  private final AuditService audit;
  private final Set<String> bootstrap;
  private final Set<String> bootstrapPrivate;
  private final Set<String> dynamic = ConcurrentHashMap.newKeySet();
  private final Set<String> dynamicPrivate = ConcurrentHashMap.newKeySet();
  private final String friday;
  private final Set<String> jiraSharedAddressHosts;

  @org.springframework.beans.factory.annotation.Autowired
  public ApprovedHosts(
    RecordStore store,
    NetworkGuard guard,
    AuditService audit,
    @Value("${platform.integration-hosts:}") String hosts,
    @Value("${platform.integration-private-hosts:}") String privateHosts,
    @Value("${platform.friday-url:http://localhost:18080}") String friday,
    @Value("${platform.jira-shared-address-hosts:}") String jiraSharedAddressHosts
  ) {
    this.store = store;
    this.guard = guard;
    this.audit = audit;
    this.bootstrap = split(hosts);
    this.bootstrapPrivate = split(privateHosts);
    this.friday = friday;
    this.jiraSharedAddressHosts = split(jiraSharedAddressHosts);
    for (String host : this.jiraSharedAddressHosts) {
      if (!host.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.atlassian\\.net")) {
        throw new IllegalArgumentException("JIRA_SHARED_ADDRESS_HOSTS requires exact Jira Cloud site hostnames");
      }
    }
  }

  public ApprovedHosts(
    RecordStore store, NetworkGuard guard, AuditService audit, String hosts, String privateHosts, String friday
  ) {
    this(store, guard, audit, hosts, privateHosts, friday, "");
  }

  /** Hand-wired construction (tests): no audit bean, so approval audit is skipped. */
  public ApprovedHosts(
    RecordStore store,
    NetworkGuard guard,
    String hosts,
    String privateHosts,
    String friday
  ) {
    this(store, guard, null, hosts, privateHosts, friday);
  }

  /**
   * Records a host as an allowed (non-private) destination, e.g. a public
   * webhook host after an explicit preview + {@code confirm:true} in
   * {@code NotifyService.enableDestination}.
   *
   * <p>ADR-01: this method NEVER confers private-host approval. A private
   * host passed here is ignored — private hosts are approved only through
   * the separate admin-only, audited {@link #approvePrivateHost} action.
   * The approval is in-memory only; it is not persisted.
   */
  public void approve(String baseUrl) {
    URI uri = URI.create(baseUrl);
    if (uri.getHost() == null) throw new IllegalArgumentException("Invalid base URL");
    String host = uri.getHost().toLowerCase(Locale.ROOT);
    if (looksPrivate(uri)) return;
    dynamic.add(host);
  }

  /**
   * Admin-only private-host approval (ADR-01). Persists one row per host in
   * the {@code private-host-approvals} record kind and writes an audit
   * record. Approving a host does NOT weaken the connected-peer check: an
   * approved host is still only reachable at private-unicast (RFC 1918 /
   * ULA) addresses — link-local, loopback, CGNAT and other reserved ranges
   * stay blocked by {@link NetworkGuard} even for approved hosts.
   */
  public ObjectNode approvePrivateHost(String host, String actor, String reason) {
    String normalized = normalizeHost(host);
    if (reason == null || reason.isBlank()) {
      throw new IllegalArgumentException("A reason is required for a private-host approval");
    }
    String id = "private-host:" + normalized;
    var row = store.parse("{}");
    try {
      var existing = store.get(APPROVALS_KIND, id);
      row.put("revision", existing.path("revision").asInt());
    } catch (RuntimeException ignored) {
      // No existing approval: fresh row (revision starts at 1 on save).
    }
    row.put("id", id);
    row.put("host", normalized);
    row.put("approvedBy", actor);
    row.put("reason", reason);
    row.put("approvedAt", Instant.now().toString());
    var saved = store.save(APPROVALS_KIND, row, actor);
    dynamic.add(normalized);
    dynamicPrivate.add(normalized);
    auditRecord(actor, "private-host:approve", normalized, "SUCCESS", reason);
    return saved;
  }

  /** Admin-only revocation of a private-host approval. The audit record preserves the history. */
  public ObjectNode revokePrivateHost(String host, String actor, String reason) {
    String normalized = normalizeHost(host);
    String id = "private-host:" + normalized;
    store.get(APPROVALS_KIND, id); // 404 when there is no such approval
    store.delete(APPROVALS_KIND, id, actor);
    dynamic.remove(normalized);
    dynamicPrivate.remove(normalized);
    auditRecord(actor, "private-host:revoke", normalized, "SUCCESS",
      reason == null ? "" : reason);
    var out = store.parse("{}");
    out.put("revoked", normalized);
    return out;
  }

  /** Persisted private-host approvals, newest first. */
  public List<ObjectNode> listPrivateHosts() {
    return store.list(APPROVALS_KIND);
  }

  /**
   * Server-side fetch check for a provider URL the platform itself calls
   * (OAuth token and accessible-resources URLs). The host must be a
   * well-known preset host, a bootstrap host, or an admin-approved private
   * host; anything else must pass the {@link NetworkGuard} as a public URL.
   * A private host that is not approved is rejected here, not silently
   * approved.
   */
  public void validateOutboundUrl(String url) {
    URI uri = URI.create(url);
    String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    if (host.isBlank()) throw new IllegalArgumentException("Invalid URL");
    if (privateApproved(host) || known().contains(host)) return;
    guard.validate(url);
  }

  /**
   * Discovery subrequest check (D14). A subrequest to an explicitly approved
   * private host is allowed; every other subrequest must pass the
   * {@link NetworkGuard} as a public URL. The previous allows()-only check
   * is gone: allowlist membership alone never authorizes a fetch.
   */
  public void checkSubrequest(String url) {
    URI uri = URI.create(url);
    if (uri.getHost() == null) throw new IllegalArgumentException("Invalid discovery subrequest");
    String host = uri.getHost().toLowerCase(Locale.ROOT);
    if (privateApproved(host)) return;
    guard.validate(url);
  }

  public boolean allows(String host) {
    if (host == null || host.isBlank()) return false;
    String normalized = host.toLowerCase(Locale.ROOT);
    if (known().contains(normalized)) return true;
    return refresh().contains(normalized);
  }

  public boolean privateApproved(String host) {
    String normalized = host == null ? "" : host.toLowerCase(Locale.ROOT);
    if (bootstrapPrivate.contains(normalized) || dynamicPrivate.contains(normalized)) return true;
    refresh();
    return bootstrapPrivate.contains(normalized) || dynamicPrivate.contains(normalized);
  }

  public URI join(ObjectNode config, String path) {
    String base = config.path("baseUrl").asText();
    URI root = URI.create(base);
    if (
      root.getHost() == null ||
      root.getUserInfo() != null ||
      root.getQuery() != null ||
      root.getFragment() != null
    ) throw new IllegalArgumentException("Invalid base URL");
    if (
      !path.isEmpty() &&
      (!path.startsWith("/") ||
        path.contains("..") ||
        path.contains("\\") ||
        path.contains("#"))
    ) throw new IllegalArgumentException("Use a relative endpoint path");
    URI uri = URI.create(base.replaceAll("/$", "") + path);
    if (
      !Objects.equals(root.getHost(), uri.getHost()) ||
      root.getPort() != uri.getPort()
    ) throw new IllegalArgumentException(
      "Endpoint must stay on the configured host"
    );
    return uri;
  }

  public URI validateConnectorBase(ObjectNode config, String path) {
    String base = config.path("baseUrl").asText();
    URI root = URI.create(base);
    boolean localFriday =
      config.path("provider").asText().equals("friday") && base.equals(friday);
    if (!localFriday) {
      String host = root.getHost() == null ? "" : root.getHost().toLowerCase(Locale.ROOT);
      if (host.isBlank()) throw new IllegalArgumentException("Invalid base URL");
      if (usesJiraSharedAddressRoute(config, root)) {
        try {
          for (var address : InetAddress.getAllByName(root.getHost())) {
            checkJiraAddress(address);
          }
        } catch (UnknownHostException e) {
          throw new IllegalArgumentException("Host cannot be resolved");
        }
      } else if (privateApproved(host) || looksPrivate(root)) {
        // Private target: allowed ONLY with an explicit approval (bootstrap
        // list or the admin-only audited action). ADR-01: connecting or
        // saving a connector never approves its host, and refresh() never
        // promotes stored hosts, so this branch is no longer dead code.
        if (!privateApproved(host)) {
          throw new IllegalArgumentException(
            "Private host '" + host + "' is not approved. An administrator must approve it first (POST /api/admin/private-hosts) with a reason."
          );
        }
        // Approval covers private-unicast (RFC 1918 / ULA) only. A resolved
        // address outside that range — link-local (cloud metadata),
        // loopback, CGNAT, multicast — is still rejected by the guard even
        // for an approved host.
        try {
          for (var address : InetAddress.getAllByName(root.getHost())) {
            if (!isPrivateUnicast(address)) guard.check(address);
          }
        } catch (UnknownHostException e) {
          throw new IllegalArgumentException("Host cannot be resolved");
        }
      } else {
        guard.validate(base);
      }
    } else if (!Set.of("http", "https").contains(root.getScheme())) {
      throw new IllegalArgumentException("Invalid Friday scheme");
    }
    return join(config, path);
  }

  /**
   * Connected-peer check (TOCTOU mitigation). This ALWAYS runs: an
   * explicitly approved private host is allowed only when the peer that was
   * actually connected is a private-unicast address; every other peer goes
   * through the guard. Approval state never skips this check.
   */
  public void checkConnectedAddress(String baseUrl, InetAddress address) {
    URI root = URI.create(baseUrl);
    String host = root.getHost() == null ? "" : root.getHost().toLowerCase(Locale.ROOT);
    if (privateApproved(host) && isPrivateUnicast(address)) return;
    guard.check(address);
  }

  void checkConnectorPeer(ObjectNode config, InetAddress address) {
    String base = config.path("baseUrl").asText();
    if (usesJiraSharedAddressRoute(config, URI.create(base))) {
      checkJiraAddress(address);
    } else {
      checkConnectedAddress(base, address);
    }
  }

  private boolean usesJiraSharedAddressRoute(ObjectNode config, URI root) {
    return config.path("provider").asText().equals("jira")
      && config.path("authType").asText().equals("JIRA_TOKEN")
      && !config.path("jiraDeployment").asText().equals("data-center")
      && "https".equalsIgnoreCase(root.getScheme())
      && (root.getPort() == -1 || root.getPort() == 443)
      && root.getHost() != null
      && jiraSharedAddressHosts.contains(root.getHost().toLowerCase(Locale.ROOT));
  }

  private void checkJiraAddress(InetAddress address) {
    if (!NetworkGuard.isSharedAddress(address)) guard.check(address);
  }

  public void enforce(String url, ObjectNode connection) {
    URI uri = URI.create(url);
    if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
      throw new IllegalArgumentException("Use an HTTP(S) URL without embedded credentials");
    }
    String host = uri.getHost().toLowerCase(Locale.ROOT);
    String site = connection == null ? ""
        : connection.path("siteHost").asText("").toLowerCase(Locale.ROOT);
    if (!(host.equals(site) || allows(host))) {
      throw new IllegalArgumentException(
        "Host must match the connection site or an approved connector host (an administrator can approve a private host via POST /api/admin/private-hosts)"
      );
    }
    // ADR-01: a private host is allowed only with an explicit approval. The
    // old code returned early for any private-looking host, which let an
    // unapproved private site through enforce() on its own (legacy rows
    // included). A public site passes; a private host that is not approved
    // is rejected even when it equals the connection site.
    if (privateApproved(host) || (host.equals(site) && !looksPrivate(uri))) return;
    if (looksPrivate(uri)) {
      throw new IllegalArgumentException(
        "Private host '" + host + "' is not approved. An administrator must approve it first (POST /api/admin/private-hosts) with a reason."
      );
    }
    guard.validate(uri.toString());
  }

  private Set<String> known() {
    Set<String> all = new HashSet<>(bootstrap);
    all.addAll(bootstrapPrivate);
    all.addAll(WELL_KNOWN_OAUTH_HOSTS);
    all.addAll(dynamic);
    all.addAll(dynamicPrivate);
    return all;
  }

  /**
   * Rebuilds the dynamic sets from the persisted admin approvals only.
   * ADR-01: stored {@code integrations}/{@code connections} rows NEVER
   * promote a host here — that promotion was the F-SEC-01 bypass (by the
   * time any guard ran, the just-saved connection had already approved its
   * own host).
   */
  private Set<String> refresh() {
    Set<String> all = known();
    for (ObjectNode row : store.list(APPROVALS_KIND)) {
      String host = row.path("host").asText("");
      if (host.isBlank()) continue;
      host = host.toLowerCase(Locale.ROOT);
      dynamicPrivate.add(host);
      all.add(host);
    }
    return all;
  }

  /**
   * Audit hook for private-host approvals (same null-guard pattern as
   * {@code ConnectionService.auditRecord}: approval audit must never break
   * the approval itself, and hand-wired tests without an audit bean keep
   * working. The reason never contains credentials or tokens.
   */
  private void auditRecord(String actor, String action, String host, String outcome, String reason) {
    if (audit == null) return;
    try {
      audit.record(actor, action, "private-host", host, outcome, reason == null ? "" : reason);
    } catch (RuntimeException ignored) {
    }
  }

  /** Bare hostname or IP literal (optionally bracketed IPv6, or a full URL whose host is used). */
  private String normalizeHost(String host) {
    if (host == null || host.isBlank()) throw new IllegalArgumentException("Enter a host to approve");
    String value = host.trim().toLowerCase(Locale.ROOT);
    try {
      URI uri = URI.create(value);
      if (uri.getHost() != null) value = uri.getHost().toLowerCase(Locale.ROOT);
    } catch (IllegalArgumentException ignored) {
      // Not a URL: treat the value as a bare host below.
    }
    if (value.startsWith("[")) {
      if (!value.endsWith("]") || value.length() < 3) throw new IllegalArgumentException("Invalid host");
      return value;
    }
    if (!value.matches("[a-z0-9._-]+") || value.startsWith(".") || value.endsWith(".") || value.contains("..")) {
      throw new IllegalArgumentException("Enter a bare hostname or IP address (no scheme, port, path or credentials)");
    }
    return value;
  }

  private boolean looksPrivate(URI uri) {
    try {
      for (var address : InetAddress.getAllByName(uri.getHost())) {
        if (isPrivateUnicast(address)) return true;
      }
    } catch (Exception ignored) {
    }
    return false;
  }

  private boolean isPrivateUnicast(InetAddress address) {
    byte[] bytes = address.getAddress();
    return bytes.length == 4 && address.isSiteLocalAddress()
      || bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
  }

  private Set<String> split(String value) {
    Set<String> out = ConcurrentHashMap.newKeySet();
    if (value == null) return out;
    for (String part : value.split(",")) if (!part.isBlank()) out.add(part.trim().toLowerCase(Locale.ROOT));
    return out;
  }
}
