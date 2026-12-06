package com.apiintel.branchrun;

import com.apiintel.repository.ResolvedRevision;
import com.apiintel.store.RecordStore;
import com.apiintel.workspace.LocalCheckoutRepositoryAccessService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/**
 * Submission, cancellation and owner-scoped visibility for repository-backed test runs.
 * Inputs are frozen at submission: the branch is resolved to an immutable commit SHA and
 * case revisions are recorded, so a run always identifies exactly what was executed.
 */
@Service
public class BranchRunService {
  public static final String KIND = "branch-runs";
  public static final Set<String> ACTIVE = Set.of("QUEUED", "CLAIMED", "BUILDING", "STARTING", "RUNNING");
  public static final Set<String> TERMINAL = Set.of("PASS", "FAIL", "ERROR", "CANCELLED");

  private final RecordStore store;
  private final LocalCheckoutRepositoryAccessService local;
  private final int maxActivePerUser;

  public BranchRunService(
      RecordStore store,
      LocalCheckoutRepositoryAccessService local,
      @Value("${BRANCH_RUN_MAX_ACTIVE_PER_USER:2}") int maxActivePerUser) {
    this.store = store;
    this.local = local;
    this.maxActivePerUser = maxActivePerUser;
  }

  public ObjectNode submit(ObjectNode body, Principal principal) {
    String actor = principal.getName();
    String requestedKey = text(body, "submissionKey", 200);
    final String submissionKey = requestedKey.isBlank()
        ? java.util.UUID.randomUUID().toString()
        : requestedKey;
    // Idempotent submission: the same key returns the originally accepted run.
    var existing = mine(actor).stream()
        .filter(run -> submissionKey.equals(run.path("submissionKey").asText()))
        .findFirst();
    if (existing.isPresent()) return existing.get();

    String sourceType = text(body, "sourceType", 40);
    if (!"LOCAL_CHECKOUT".equals(sourceType)) {
      throw new IllegalArgumentException(
          "Only local Git checkout sources are supported for branch runs in this phase");
    }
    String rootId = text(body, "rootId", 80);
    String ref = text(body, "branch", 200);
    if (rootId.isBlank() || ref.isBlank()) {
      throw new IllegalArgumentException("Choose a repository checkout and branch");
    }
    // Authorization and ref resolution happen before anything is persisted.
    ResolvedRevision resolved = local.resolveLocalCheckout(rootId, ref, principal);

    List<String> caseIds = expandCases(body);
    if (caseIds.isEmpty()) {
      throw new IllegalArgumentException("Choose at least one test case");
    }
    var cases = new ArrayList<ObjectNode>();
    for (String caseId : caseIds) {
      var testCase = store.get("tests", caseId);
      cases.add(testCase);
    }

    long active = mine(actor).stream().filter(run -> ACTIVE.contains(run.path("status").asText())).count();
    if (active >= maxActivePerUser) {
      throw new IllegalArgumentException(
          "You already have " + active + " active branch runs. Wait for one to finish or cancel it.");
    }

    var input = store.parse("{}");
    input.put("sourceType", sourceType);
    input.put("rootId", rootId);
    input.put("repository", resolved.repository());
    input.put("requestedRef", resolved.requestedRef());
    input.put("commitSha", resolved.commitSha());
    input.put("resolvedAt", resolved.resolvedAt().toString());
    var caseList = input.putArray("cases");
    for (var testCase : cases) {
      var entry = store.parse("{}");
      entry.put("caseId", testCase.path("id").asText());
      entry.put("caseRevision", testCase.path("revision").asInt());
      entry.put("title", testCase.path("title").asText());
      caseList.add(entry);
    }
    var environment = store.parse("{}");
    if (body.path("environment").isObject()) {
      body.path("environment").fields().forEachRemaining(field -> {
        if (field.getKey().length() <= 120 && field.getValue().asText().length() <= 4000) {
          environment.put(field.getKey(), field.getValue().asText());
        }
      });
    }
    input.set("environment", environment);
    var profile = input.putObject("buildProfile");
    profile.put("name", text(body.path("buildProfile"), "name", 120));
    profile.put("buildCommand", text(body.path("buildProfile"), "buildCommand", 2000));
    profile.put("startCommand", text(body.path("buildProfile"), "startCommand", 2000));
    profile.put("healthUrl", text(body.path("buildProfile"), "healthUrl", 500));
    profile.put("baseUrl", text(body.path("buildProfile"), "baseUrl", 500));
    int timeoutSeconds = (int) Math.min(Math.max(body.path("timeoutSeconds").asInt(900), 60), 3600);
    input.put("timeoutSeconds", timeoutSeconds);

    var run = store.parse("{}");
    run.put("submissionKey", submissionKey);
    run.put("status", "QUEUED");
    run.put("cancelRequested", false);
    run.put("retryCount", 0);
    run.set("input", input);
    run.put("initiator", actor);
    run.put("createdAt", Instant.now().toString());
    run.putArray("results");
    run.put("log", "");
    return store.save(KIND, run, actor);
  }

  public List<ObjectNode> list(Principal principal) {
    if (isAdmin(principal)) return store.list(KIND);
    return mine(principal.getName());
  }

  public ObjectNode get(String id, Principal principal) {
    var run = store.get(KIND, id);
    requireAccess(run, principal);
    return run;
  }

  public ObjectNode cancel(String id, Principal principal) {
    var run = store.get(KIND, id);
    requireAccess(run, principal);
    String status = run.path("status").asText();
    if (TERMINAL.contains(status)) return run;
    if ("QUEUED".equals(status)) {
      run.put("status", "CANCELLED");
      run.put("finishedAt", Instant.now().toString());
      appendLog(run, "Run cancelled while queued.");
      return store.save(KIND, run, principal.getName());
    }
    run.put("cancelRequested", true);
    return store.save(KIND, run, principal.getName());
  }

  /** Log pagination: returns at most `limit` characters starting at `offset` of the redacted log. */
  public ObjectNode log(String id, int offset, int limit, Principal principal) {
    var run = get(id, principal);
    String log = run.path("log").asText();
    int safeOffset = Math.min(Math.max(offset, 0), log.length());
    int end = Math.min(log.length(), safeOffset + Math.min(Math.max(limit, 1), 20000));
    var page = store.parse("{}");
    page.put("offset", safeOffset);
    page.put("end", end);
    page.put("total", log.length());
    page.put("status", run.path("status").asText());
    page.put("content", log.substring(safeOffset, end));
    return page;
  }

  List<ObjectNode> mine(String actor) {
    return store.list(KIND).stream()
        .filter(run -> actor.equals(run.path("owner").asText()))
        .toList();
  }

  void requireAccess(ObjectNode run, Principal principal) {
    if (isAdmin(principal)) return;
    if (!principal.getName().equals(run.path("owner").asText())) {
      throw new IllegalArgumentException("You do not have access to this run");
    }
  }

  static boolean isAdmin(Principal principal) {
    return principal instanceof Authentication auth && auth.getAuthorities().stream()
        .anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
  }

  static void appendLog(ObjectNode run, String line) {
    String current = run.path("log").asText();
    String next = current + line + "\n";
    if (next.length() > 200000) {
      next = next.substring(next.length() - 200000);
    }
    run.put("log", next);
  }

  private List<String> expandCases(ObjectNode body) {
    var ids = new LinkedHashSet<String>();
    if (body.path("caseIds").isArray()) {
      body.path("caseIds").forEach(node -> {
        if (node.asText().length() <= 80) ids.add(node.asText());
      });
    }
    String suiteKind = text(body, "suiteKind", 20);
    String suiteId = text(body, "suiteId", 80);
    if (!suiteId.isBlank()) {
      if (!Set.of("suites", "plans").contains(suiteKind)) {
        throw new IllegalArgumentException("Choose suites or plans");
      }
      store.get(suiteKind, suiteId).path("caseIds")
          .forEach(node -> ids.add(node.asText()));
    }
    if (ids.size() > 200) throw new IllegalArgumentException("A branch run is limited to 200 cases");
    return List.copyOf(ids);
  }

  static String text(com.fasterxml.jackson.databind.JsonNode node, String field, int max) {
    if (node == null || !node.path(field).isTextual()) return "";
    String value = node.path(field).asText().strip();
    if (value.length() > max) {
      throw new IllegalArgumentException("Value for " + field + " is too long");
    }
    return value;
  }
}
