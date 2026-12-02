package com.apiintel.studio;

import com.apiintel.activity.ActivityLog;
import com.apiintel.integrations.ApprovedHosts;
import com.apiintel.integrations.ConnectionService;
import com.apiintel.policy.PolicyService;
import com.apiintel.security.CaptureSanitizer;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Service;

/**
 * Browser UI operations (§12): declarative, executable connector steps
 * beyond network replay.
 *
 * <p>An operation is stored per connection as a {@code browser-ui-operations}
 * record: a name and an ordered list of steps (see {@link UiOperation}).
 * A run opens the connection's persistent browser profile headless (so
 * the paired sign-in session is reused), executes the steps through the
 * typed {@link BrowserLauncher.BrowserHandle} primitives, and stores a
 * {@code browser-ui-runs} history record. Runs support dry runs (mutating
 * steps are skipped with a note), per-step timeouts, cancellation, and
 * step-by-step results.
 *
 * <p>What is never stored: entered values (only their length), full
 * extracted text (only a scrubbed 500-character preview — the full value
 * is returned in the run response), raw URLs with query strings
 * (scrubbed), and screenshots. Screenshots are deliberately not captured
 * in this chunk: a screenshot can contain session material, and storing
 * one needs the redaction pass §12 calls for — the run record reserves
 * a {@code screenshotRef} field for that follow-up.
 *
 * <p>What is not implemented: resuming a run paused at a
 * {@code requestUserInteraction} step. The run stops with status
 * {@code WAITING_FOR_USER} and the prompt; the user completes the
 * interaction in the studio browser and starts a new run.
 */
@Service
public class UiOperationService {

  /** Maximum extracted-text preview stored in a run record. */
  public static final int EXTRACT_PREVIEW_LIMIT = 500;

  private final RecordStore store;
  private final ConnectionService connections;
  private final ApprovedHosts approved;
  private final ActivityLog activity;
  private final Path profileRoot;
  private final Map<String, AtomicBoolean> running = new ConcurrentHashMap<>();
  private BrowserLauncher launcher;

  /**
   * Policy modes (§55). Optional injection following the launcher pattern:
   * when Spring does not supply one, the permissive default means no modes
   * are active and behaviour is unchanged.
   */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private PolicyService policies = PolicyService.permissive();

  public void policies(PolicyService policies) {
    this.policies = policies;
  }

  /**
   * Concurrency bounds (D8). Optional injection: a run holds one browser
   * slot for its duration.
   */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  private BrowserSessionLimits limits = BrowserSessionLimits.defaults();

  public void limits(BrowserSessionLimits limits) {
    this.limits = limits;
  }

  public UiOperationService(RecordStore store, ConnectionService connections,
      ApprovedHosts approved, ActivityLog activity,
      @org.springframework.beans.factory.annotation.Value("${platform.browser-profiles:./data/browser-profiles}") String profileRoot,
      @org.springframework.beans.factory.annotation.Autowired(required = false) BrowserLauncher launcher) {
    this.store = store;
    this.connections = connections;
    this.approved = approved;
    this.activity = activity;
    this.profileRoot = Path.of(profileRoot);
    this.launcher = launcher == null ? new PlaywrightBrowserLauncher() : launcher;
  }

  public void launcher(BrowserLauncher launcher) {
    this.launcher = launcher;
  }

  // ------------------------------------------------------------ definitions

  public ObjectNode saveOperation(String connectionId, ObjectNode input, String username) {
    var connection = connections.getOwned(connectionId, username);
    String name = input.path("name").asText("").trim();
    if (name.isBlank() || name.length() > 200) throw new IllegalArgumentException("Enter an operation name");
    var problems = UiOperation.validateSteps(input.path("steps"));
    if (!problems.isEmpty()) {
      throw new IllegalArgumentException("Invalid operation steps: " + String.join("; ", problems));
    }
    // Every navigation/download target must be an approved host now, not
    // only at run time — a stored operation must never smuggle a new host.
    for (JsonNode step : input.path("steps")) {
      String kind = step.path("kind").asText("");
      if ("navigate".equals(kind) || "download".equals(kind)) {
        String url = step.path("url").asText("");
        if (!url.startsWith("{{")) approved.enforce(url, connection);
      }
    }
    var op = store.parse("{}");
    op.put("owner", username);
    op.put("ownerId", connection.path("ownerId").asText());
    op.put("connectionId", connectionId);
    op.put("name", name);
    op.put("description", input.path("description").asText(""));
    op.set("steps", input.path("steps").deepCopy());
    var warnings = op.putArray("warnings");
    UiOperation.warnings(input.path("steps")).forEach(warnings::add);
    op.put("createdAt", Instant.now().toString());
    op.put("updatedAt", Instant.now().toString());
    return store.save("browser-ui-operations", op, username);
  }

  public List<ObjectNode> listOperations(String connectionId, String username) {
    var connection = connections.getOwned(connectionId, username);
    return store.list("browser-ui-operations").stream()
        .filter(o -> connectionId.equals(o.path("connectionId").asText()))
        .filter(o -> connection.path("ownerId").asText().equals(o.path("ownerId").asText()))
        .toList();
  }

  public ObjectNode getOperation(String id, String username) {
    return ownedOperation(id, username);
  }

  // ------------------------------------------------------------------- runs

  public ObjectNode runOperation(String operationId, ObjectNode input, String username) {
    policies.requireBrowserAutomationAllowed();
    var op = ownedOperation(operationId, username);
    var connection = connections.getOwned(op.path("connectionId").asText(), username);
    boolean dryRun = input.path("dryRun").asBoolean(false);
    var runInputs = new HashMap<String, String>();
    input.path("inputs").fields().forEachRemaining(f -> runInputs.put(f.getKey(), f.getValue().asText("")));

    limits.acquireBrowser(username);
    try {
    var run = store.parse("{}");
    run.put("owner", username);
    run.put("ownerId", op.path("ownerId").asText());
    run.put("connectionId", connection.path("id").asText());
    run.put("operationId", operationId);
    run.put("operationName", op.path("name").asText(""));
    run.put("dryRun", dryRun);
    run.put("status", "RUNNING");
    run.put("startedAt", Instant.now().toString());
    run.putArray("steps");
    run = store.save("browser-ui-runs", run, username);
    String runId = run.path("id").asText();
    var cancelled = new AtomicBoolean(false);
    running.put(runId, cancelled);
    var results = run.putArray("steps");
    var extracted = store.parse("{}");
    try {
      Path profile = profileDir(op.path("ownerId").asText(), connection.path("id").asText());
      var runtime = connections.runtimeConfig(connection);
      runtime.put("browserProfileDir", profile.toString());
      try (var handle = launcher.open(new BrowserLauncher.OpenRequest(
          runtime, true, url -> {}, capture -> {}, action -> {}, cancelled::get))) {
        String baseUrl = connection.path("baseUrl").asText("");
        // D6 reasoning, applied to UI runs: a run whose first step is not
        // a navigation starts on a blank page — navigate to the provider
        // origin first so relative work has a page to run on.
        boolean firstIsNavigate = op.path("steps").size() > 0
            && "navigate".equals(op.path("steps").get(0).path("kind").asText(""));
        if (!baseUrl.isBlank() && !firstIsNavigate) {
          handle.navigate(baseUrl);
          var implicit = results.addObject();
          implicit.put("kind", "navigate");
          implicit.put("status", "ok");
          implicit.put("note", "Implicit navigation to the connection base URL");
        }
        int index = 0;
        for (JsonNode step : op.path("steps")) {
          if (cancelled.get()) {
            finishRun(run, username, "CANCELLED", "Cancelled by the user");
            return run;
          }
          var result = results.addObject();
          result.put("kind", step.path("kind").asText(""));
          result.put("step", index + 1);
          long started = System.currentTimeMillis();
          try {
            executeStep(handle, step, runInputs, dryRun, connection, profile, result, extracted);
            result.put("status", "ok");
          } catch (UnsupportedOperationException e) {
            result.put("status", "failed");
            result.put("error", "This browser does not support the step: " + e.getMessage());
            finishRun(run, username, "FAILED", "Step " + (index + 1) + " is not supported by this browser");
            return run;
          } catch (RuntimeException e) {
            result.put("status", "failed");
            result.put("error", CaptureSanitizer.scrubText(truncate(e.getMessage(), 300)));
            finishRun(run, username, "FAILED", "Step " + (index + 1) + " failed: "
                + CaptureSanitizer.scrubText(truncate(e.getMessage(), 200)));
            return run;
          } finally {
            result.put("ms", System.currentTimeMillis() - started);
          }
          if ("requestUserInteraction".equals(step.path("kind").asText(""))) {
            // The run pauses here by design (see class Javadoc): the user
            // completes the interaction and starts a new run.
            finishRun(run, username, "WAITING_FOR_USER",
                step.path("prompt").asText("User interaction requested"));
            return run;
          }
          index++;
        }
      }
      finishRun(run, username, "COMPLETED", dryRun ? "Dry run completed" : "Run completed");
      run.set("extracted", extracted);
      return run;
    } catch (RuntimeException e) {
      finishRun(run, username, "FAILED",
          CaptureSanitizer.scrubText(truncate(e.getMessage() == null ? "Run failed" : e.getMessage(), 300)));
      return run;
    } finally {
      running.remove(runId);
    }
    } finally {
      // Acquired before the run record was created: release even when
      // run creation itself throws.
      limits.releaseBrowser(username);
    }
  }

  public ObjectNode cancelRun(String runId, String username) {
    var run = store.get("browser-ui-runs", runId);
    if (!username.equals(run.path("owner").asText())) {
      throw new org.springframework.security.access.AccessDeniedException("Run belongs to another user");
    }
    var flag = running.get(runId);
    if (flag != null) flag.set(true);
    if ("RUNNING".equals(run.path("status").asText())) {
      run.put("status", "CANCELLED");
      run.put("completedAt", Instant.now().toString());
      store.save("browser-ui-runs", run, username);
    }
    return run;
  }

  public List<ObjectNode> runsForOperation(String operationId, String username) {
    ownedOperation(operationId, username);
    return store.list("browser-ui-runs").stream()
        .filter(r -> operationId.equals(r.path("operationId").asText()))
        .filter(r -> username.equals(r.path("owner").asText()))
        .toList();
  }

  public ObjectNode getRun(String runId, String username) {
    var run = store.get("browser-ui-runs", runId);
    if (!username.equals(run.path("owner").asText())) {
      throw new org.springframework.security.access.AccessDeniedException("Run belongs to another user");
    }
    return run;
  }

  // ------------------------------------------------------------ execution

  private void executeStep(BrowserLauncher.BrowserHandle handle, JsonNode step,
      Map<String, String> inputs, boolean dryRun, ObjectNode connection, Path profile,
      ObjectNode result, ObjectNode extracted) {
    String kind = step.path("kind").asText("");
    int timeout = UiOperation.timeoutMs(step);
    String selector = step.path("selector").asText("");
    switch (kind) {
      case "navigate" -> {
        String url = UiOperation.substitute(step.path("url").asText(""), inputs);
        approved.enforce(url, connection);
        handle.navigate(url);
        result.put("url", CaptureSanitizer.scrubUrl(url));
      }
      case "wait" -> {
        if (step.hasNonNull("selector") && !step.path("selector").asText("").isBlank()) handle.waitForSelector(selector, timeout);
        else handle.waitForLoadState(timeout);
      }
      case "locate" -> handle.waitForSelector(selector, timeout);
      case "waitFor" -> {
        handle.waitForSelector(selector, timeout);
        if (step.hasNonNull("expectedText")) {
          String text = handle.extractText(selector);
          String expected = UiOperation.substitute(step.path("expectedText").asText(""), inputs);
          if (text == null || !text.contains(expected)) {
            throw new IllegalStateException("Expected text not found for selector " + selector);
          }
        }
      }
      case "enter" -> {
        if (dryRun) {
          result.put("note", "Skipped in dry run (mutating step)");
          result.put("valueLength", UiOperation.substitute(step.path("value").asText(""), inputs).length());
          return;
        }
        String value = UiOperation.substitute(step.path("value").asText(""), inputs);
        handle.fill(selector, value);
        // Never store the entered value — only its length.
        result.put("valueLength", value.length());
      }
      case "click" -> {
        if (dryRun) {
          result.put("note", "Skipped in dry run (mutating step)");
          return;
        }
        handle.click(selector);
      }
      case "extract" -> {
        String text = handle.extractText(selector);
        String name = step.path("name").asText("");
        extracted.put(name, text == null ? "" : text);
        result.put("preview", CaptureSanitizer.scrubText(truncate(text == null ? "" : text, EXTRACT_PREVIEW_LIMIT)));
      }
      case "download" -> {
        if (dryRun) {
          result.put("note", "Skipped in dry run (mutating step)");
          return;
        }
        String url = UiOperation.substitute(step.path("url").asText(""), inputs);
        approved.enforce(url, connection);
        Path targetDir = profile.resolve("downloads");
        try {
          Files.createDirectories(targetDir);
        } catch (IOException e) {
          throw new IllegalStateException("Cannot create download directory", e);
        }
        Path saved = handle.download(url, targetDir);
        result.put("file", saved.getFileName().toString());
      }
      case "requestUserInteraction" -> result.put("prompt", step.path("prompt").asText(""));
      default -> throw new IllegalArgumentException("Unknown step kind: " + kind);
    }
    if (!selector.isBlank()) {
      result.put("selector", selector);
      UiOperation.selectorWarning(selector).ifPresent(w -> result.put("selectorWarning", w));
    }
  }

  private void finishRun(ObjectNode run, String username, String status, String message) {
    run.put("status", status);
    run.put("completedAt", Instant.now().toString());
    run.put("message", message);
    store.save("browser-ui-runs", run, username);
    activity.emit(run.path("ownerId").asText(), run.path("connectionId").asText(), null,
        "UI_OPERATION_" + status, run.path("operationName").asText("") + ": " + message);
  }

  private ObjectNode ownedOperation(String id, String username) {
    var op = store.get("browser-ui-operations", id);
    if (!username.equals(op.path("owner").asText())) {
      throw new org.springframework.security.access.AccessDeniedException("Operation belongs to another user");
    }
    return op;
  }

  Path profileDir(String ownerId, String connectionId) {
    Path dir = profileRoot.resolve(ownerId).resolve(connectionId);
    try {
      Files.createDirectories(dir);
      try {
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
      } catch (UnsupportedOperationException ignored) {
        // Windows ACLs already scope the directory to the current user.
      }
    } catch (IOException e) {
      throw new IllegalArgumentException("Cannot create browser profile directory");
    }
    return dir;
  }

  private static String truncate(String value, int max) {
    if (value == null) return "";
    return value.length() > max ? value.substring(0, max) : value;
  }
}
