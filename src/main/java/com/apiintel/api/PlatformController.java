package com.apiintel.api;

import com.apiintel.security.PlatformUserService;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class PlatformController {

  private final RecordStore store;
  private final com.apiintel.workspace.SpecService specs;
  private final com.apiintel.workspace.WorkspaceArtifacts artifacts;
  private final PlatformUserService users;

  public PlatformController(
    RecordStore store,
    com.apiintel.workspace.SpecService specs,
    com.apiintel.workspace.WorkspaceArtifacts artifacts,
    PlatformUserService users
  ) {
    this.store = store;
    this.specs = specs;
    this.artifacts = artifacts;
    this.users = users;
  }

  @GetMapping("/csrf")
  public Map<String, String> csrf(CsrfToken token) {
    return Map.of("token", token.getToken(), "header", token.getHeaderName());
  }

  @GetMapping("/me")
  public Map<String, Object> me(Authentication a) {
    var profile = users.findByUsername(a.getName()).map(users::publicView).orElse(Map.of());
    var out = new LinkedHashMap<String, Object>();
    out.put("name", a.getName());
    out.put("roles", a.getAuthorities());
    out.put("id", profile.getOrDefault("id", ""));
    out.put("displayName", profile.getOrDefault("displayName", a.getName()));
    return out;
  }

  /**
   * Silent session probe used by the browser shell on initial load. Unlike
   * {@link #me}, this endpoint is intentionally public and returns no body
   * when there is no authenticated platform session, avoiding an expected
   * 401 network error in the browser console. It exposes no user data until
   * a real non-anonymous authentication exists.
   */
  @GetMapping("/session")
  public Map<String, Object> session(Authentication a) {
    if (a == null || !a.isAuthenticated() || a instanceof AnonymousAuthenticationToken) return null;
    return me(a);
  }

  /**
   * F-SEC-02: generic record reads are owner-scoped. A non-ADMIN caller sees
   * only rows they own (see {@link #owns}); rows without any owner — created
   * before owner-stamping landed in {@code RecordStore.save} — are visible
   * to ADMIN only until they are re-saved. Per-kind policy:
   * <ul>
   *   <li>owner-scoped (default): specs, collections, history, stories,
   *       team, sprints, leaves, holidays, tests, suites, plans, runs,
   *       diagrams, events, splunk-templates, splunk-jobs,
   *       report-definitions, alert-rules, notify-destinations,
   *       investigations, connector-versions, playbooks, cost-limits.
   *       {@code events} additionally shows PENDING rows to REVIEWERs, so
   *       the approvals queue keeps working.</li>
   *   <li>shared, readable by any authenticated user: {@code rules}
   *       (ADMIN-written lint policy, no secrets) and
   *       {@code governance-runs} (evaluation snapshot; per-spec scores
   *       are filtered to the caller's own specs).</li>
   *   <li>{@code integrations}: shared, but served as the redacted public
   *       view (same projection as {@code GET /api/connections/definitions}),
   *       never the raw row.</li>
   *   <li>{@code environments}: ADMIN-only here; other roles use the
   *       dedicated {@code /api/environments} endpoint, which serves
   *       redacted values.</li>
   *   <li>blocked here entirely (dedicated endpoints exist):
   *       {@code ai-drafts}, {@code ai-checks}, {@code connections},
   *       {@code captured-requests}, {@code discovery-sessions},
   *       {@code private-host-approvals}.</li>
   * </ul>
   */
  @GetMapping("/records/{kind}")
  public List<ObjectNode> list(@PathVariable String kind, Authentication auth) {
    checkPublicKind(kind);
    if (kind.equals("integrations")) {
      return store.list(kind).stream().map(this::publicDefinitionView).toList();
    }
    if (ADMIN_ONLY_READ.contains(kind) && !isAdmin(auth)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,
        "Only administrators can list " + kind + " here; use the dedicated endpoint");
    }
    var rows = store.list(kind);
    if (isAdmin(auth)) return rows;
    String username = auth == null ? "" : auth.getName();
    String ownerId = ownerIdFor(username);
    boolean reviewer = hasRole(auth, "REVIEWER");
    Set<String> ownedSpecIds = kind.equals("governance-runs") ? ownedSpecIds(username, ownerId) : Set.of();
    return rows.stream()
      .filter(row -> visible(kind, row, username, ownerId, reviewer))
      .map(row -> filterGovernanceRun(kind, row, ownedSpecIds))
      .filter(Objects::nonNull)
      .toList();
  }

  @GetMapping("/records/{kind}/{id}")
  public ObjectNode get(@PathVariable String kind, @PathVariable String id, Authentication auth) {
    checkPublicKind(kind);
    var row = scopedGet(kind, id, auth);
    return kind.equals("integrations") ? publicDefinitionView(row) : row;
  }

  @PostMapping("/records/{kind}")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  @org.springframework.transaction.annotation.Transactional
  public ObjectNode save(
    @PathVariable String kind,
    @RequestBody ObjectNode data,
    Principal p
  ) {
    checkPublicKind(kind);
    if (
      Set.of("environments", "integrations", "rules", "events", "governance-runs").contains(
        kind
      )
    ) throw new IllegalArgumentException(
      "Use the dedicated settings endpoints"
    );
    if (kind.equals("specs")) {
      var parsed=data.has("source")?specs.parse(data.path("source").asText()):specs.parse(data.path("document").toString());
      data.put("contractHash",com.apiintel.workspace.WorkspaceArtifacts.hash(parsed));
      data.set("document",parsed);if(!data.has("source"))data.put("source",parsed.toPrettyString());
      data.put("name",parsed.path("info").path("title").asText("API"));data.put("version",parsed.path("info").path("version").asText("1.0"));
      data.remove(java.util.List.of("reviewer","reviewRequestedBy"));
      var status = data.path("status").asText("DRAFT");
      if (!status.equals("DRAFT")) throw new IllegalArgumentException(
        "Editing a spec requires DRAFT status; approval must be requested again"
      );
    }
    var saved=store.save(kind, data, p.getName());
    if(kind.equals("specs"))artifacts.prepare(saved,p.getName());
    return saved;
  }

  @DeleteMapping("/records/{kind}/{id}")
  @PreAuthorize("hasRole('ADMIN')")
  public void delete(
    @PathVariable String kind,
    @PathVariable String id,
    Principal p
  ) {
    checkPublicKind(kind);
    if (kind.equals("environments")) throw new IllegalArgumentException("Use the environments endpoint");
    store.delete(kind, id, p.getName());
  }

  @GetMapping("/records/{kind}/{id}/versions")
  public List<ObjectNode> versions(
    @PathVariable String kind,
    @PathVariable String id,
    Authentication auth
  ) {
    checkPublicKind(kind);
    scopedGet(kind, id, auth); // 404 unless the caller may see this record
    // Revision payloads are raw historical rows: never serve them for
    // integrations or ADMIN-only kinds to a non-ADMIN caller.
    if (!isAdmin(auth) && (kind.equals("integrations") || ADMIN_ONLY_READ.contains(kind))) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,
        "Only administrators can read revisions of " + kind);
    }
    return store.versions(kind, id);
  }

  @PostMapping("/records/{kind}/{id}/restore/{revision}")
  @PreAuthorize("hasAnyRole('ADMIN','TESTER')")
  public ObjectNode restore(
    @PathVariable String kind,
    @PathVariable String id,
    @PathVariable int revision,
    Authentication auth
  ) {
    if (!kind.equals("tests")) throw new IllegalArgumentException(
      "Only test cases support restore"
    );
    scopedGet(kind, id, auth); // TESTERs may restore only their own tests
    return store.restore(kind, id, revision, auth.getName());
  }

  @GetMapping("/audit")
  @PreAuthorize("hasRole('ADMIN')")
  public List<Map<String, Object>> audit() {
    return store.audit();
  }
  private void checkPublicKind(String kind) {
    if (Set.of("ai-drafts", "ai-checks", "connections", "captured-requests", "discovery-sessions",
        "browser-ui-operations", "browser-ui-runs", "private-host-approvals", "repository-roots", "branch-runs", "browser-tabs").contains(kind)) {
      throw new IllegalArgumentException("Use the dedicated connection, discovery or admin endpoints");
    }
  }

  /** Kinds whose rows are shared team configuration, readable by any authenticated user. */
  private static final Set<String> SHARED_READABLE = Set.of("rules", "governance-runs");

  /** Kinds readable through the generic endpoints by ADMIN only (a dedicated endpoint serves other roles). */
  private static final Set<String> ADMIN_ONLY_READ = Set.of("environments");

  private boolean isAdmin(Authentication auth) {
    return hasRole(auth, "ADMIN");
  }

  private boolean hasRole(Authentication auth, String role) {
    return auth != null && auth.getAuthorities().stream()
      .anyMatch(a -> ("ROLE_" + role).equals(a.getAuthority()));
  }

  private String ownerIdFor(String username) {
    if (username == null || username.isBlank()) return "";
    return users.findByUsername(username)
      .map(m -> String.valueOf(m.getOrDefault("id", "")))
      .orElse("");
  }

  /** The caller's own specs, by id — used to filter governance-run scores. */
  private Set<String> ownedSpecIds(String username, String ownerId) {
    return store.list("specs").stream()
      .filter(spec -> owns(spec, username, ownerId))
      .map(spec -> spec.path("id").asText())
      .collect(java.util.stream.Collectors.toSet());
  }

  private boolean visible(String kind, ObjectNode row, String username, String ownerId, boolean reviewer) {
    if (SHARED_READABLE.contains(kind)) return true;
    if (owns(row, username, ownerId)) return true;
    // The approvals queue: a reviewer must be able to see (and approve)
    // other users' PENDING events; anything else stays owner-scoped.
    if (kind.equals("events") && reviewer && "PENDING".equals(row.path("status").asText())) return true;
    return false;
  }

  private boolean owns(ObjectNode row, String username, String ownerId) {
    if (username != null && !username.isBlank()
        && (username.equals(row.path("owner").asText())
          || username.equals(row.path("requester").asText()))) return true;
    return ownerId != null && !ownerId.isBlank() && ownerId.equals(row.path("ownerId").asText());
  }

  /**
   * Loads one record if the caller may see it. A record that belongs to
   * another user (or an ADMIN-only kind for a non-ADMIN) is reported as
   * NOT_FOUND, so the response never leaks whether it exists.
   */
  private ObjectNode scopedGet(String kind, String id, Authentication auth) {
    var row = store.get(kind, id); // 404 when missing
    if (isAdmin(auth)) return row;
    if (kind.equals("integrations")) return row; // the caller serves the redacted public view
    if (ADMIN_ONLY_READ.contains(kind)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,
        "Only administrators can read " + kind + " here; use the dedicated endpoint");
    }
    String username = auth == null ? "" : auth.getName();
    String ownerId = ownerIdFor(username);
    if (!visible(kind, row, username, ownerId, hasRole(auth, "REVIEWER"))) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
    }
    if (kind.equals("governance-runs")) {
      var filtered = filterGovernanceRun(kind, row, ownedSpecIds(username, ownerId));
      if (filtered == null) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
      }
      return filtered;
    }
    return row;
  }

  /**
   * Governance runs are shared evaluation snapshots, but their per-spec
   * scores name other users' specs. A non-ADMIN caller sees only the scores
   * for specs they own, with the aggregate recomputed from the visible
   * scores; a run with no visible score is hidden entirely (null).
   */
  private ObjectNode filterGovernanceRun(String kind, ObjectNode row, Set<String> ownedSpecIds) {
    if (!kind.equals("governance-runs")) return row;
    var scores = row.path("scores");
    if (!scores.isArray()) return row;
    var view = row.deepCopy();
    var visible = view.putArray("scores");
    double total = 0;
    int count = 0;
    for (JsonNode score : scores) {
      if (!ownedSpecIds.contains(score.path("specId").asText())) continue;
      visible.add(score.deepCopy());
      total += score.path("score").asDouble(0);
      count++;
    }
    if (count == 0) return null;
    view.put("score", Math.round(total / count));
    return view;
  }

  /** Same redacted projection as IntegrationService.publicDefinition: never serve raw credential references. */
  private ObjectNode publicDefinitionView(ObjectNode row) {
    var view = row.deepCopy();
    view.remove(List.of("token", "password", "clientSecret", "credential"));
    view.put("kind", "definition");
    return view;
  }
}
