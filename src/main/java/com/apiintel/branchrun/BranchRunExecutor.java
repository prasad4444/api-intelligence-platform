package com.apiintel.branchrun;

import com.apiintel.network.RequestService;
import com.apiintel.repository.RepositoryRootService;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;

/**
 * Executes one claimed branch run in an isolated temporary workspace. The developer's
 * checkout is never mutated: the resolved commit is materialized through a separate
 * clone. Build and startup output is captured, redacted and bounded; failure classes
 * (build, startup, configuration, infrastructure, test) are distinguished.
 */
@Service
public class BranchRunExecutor {
  private final RecordStore store;
  private final RepositoryRootService roots;
  private final RequestService requests;

  public BranchRunExecutor(RecordStore store, RepositoryRootService roots, RequestService requests) {
    this.store = store;
    this.roots = roots;
    this.requests = requests;
  }

  /** Executes the run record to a terminal state. The record must already be claimed. */
  public void execute(String runId) {
    ObjectNode run;
    try {
      run = store.get(BranchRunService.KIND, runId);
    } catch (RuntimeException missing) {
      return;
    }
    String actor = run.path("initiator").asText();
    var log = new StringBuffer();
    Set<String> secrets = secrets(run);
    Path workspace = null;
    Process serviceProcess = null;
    try {
      workspace = Files.createTempDirectory("branch-run-");
      var input = run.path("input");
      int timeoutSeconds = input.path("timeoutSeconds").asInt(900);
      Instant deadline = Instant.now().plusSeconds(timeoutSeconds);

      var profile = input.path("buildProfile");
      boolean build = !profile.path("buildCommand").asText().isBlank();
      boolean start = !profile.path("startCommand").asText().isBlank();
      String baseUrlOverride = profile.path("baseUrl").asText();

      if (build || start) {
        status(run, "BUILDING", actor, log, "Materializing commit " + input.path("commitSha").asText());
        Path root = roots.authorize(input.path("rootId").asText(), () -> actor);
        Path clone = workspace.resolve("repo");
        materialize(root, input.path("commitSha").asText(), clone, log);

        if (build) {
          status(run, "BUILDING", actor, log, "Running build: " + abbreviate(profile.path("buildCommand").asText()));
          int exit = runCommand(profile.path("buildCommand").asText(), clone, log,
              Duration.between(Instant.now(), deadline).toSeconds());
          if (exit != 0) {
            finish(run, "ERROR", "BUILD_FAILURE", actor, log, "Build exited with code " + exit);
            return;
          }
        }
        if (start) {
          if (cancelled(runId)) {
            finish(run, "CANCELLED", null, actor, log, "Run cancelled before startup.");
            return;
          }
          status(run, "STARTING", actor, log, "Starting service: " + abbreviate(profile.path("startCommand").asText()));
          serviceProcess = spawn(profile.path("startCommand").asText(), clone, log);
          String health = profile.path("healthUrl").asText();
          if (!health.isBlank() && !waitForHealth(health, serviceProcess, deadline, log)) {
            finish(run, "ERROR", "STARTUP_FAILURE", actor, log,
                "Service did not become healthy at the configured URL before the deadline");
            return;
          }
        }
      } else {
        status(run, "RUNNING", actor, log, "Direct API execution against the configured environment");
      }

      status(run, "RUNNING", actor, log, "Executing " + input.path("cases").size() + " case(s) at commit "
          + input.path("commitSha").asText().substring(0, Math.min(12, input.path("commitSha").asText().length())));
      int pass = 0, fail = 0, error = 0;
      boolean configFailure = false;
      var results = run.putArray("results");
      for (var entry : input.path("cases")) {
        if (cancelled(runId)) {
          finish(run, "CANCELLED", null, actor, log, "Run cancelled by the initiator.");
          return;
        }
        if (Instant.now().isAfter(deadline)) {
          finish(run, "ERROR", "INFRASTRUCTURE_FAILURE", actor, log, "Run exceeded its bounded timeout");
          return;
        }
        var result = store.parse("{}");
        result.put("caseId", entry.path("caseId").asText());
        result.put("caseRevision", entry.path("caseRevision").asInt());
        result.put("title", entry.path("title").asText());
        try {
          var outcome = executeCase(entry.path("caseId").asText(), input, baseUrlOverride, actor, secrets);
          result.put("status", outcome.status());
          result.put("expectedStatus", outcome.expectedStatus());
          result.put("observedStatus", outcome.observedStatus());
          if (!outcome.detail().isBlank()) result.put("detail", outcome.detail());
          if ("PASS".equals(outcome.status())) pass++;
          else fail++;
          log.append(outcome.status()).append(' ').append(entry.path("title").asText()).append('\n');
        } catch (ConfigException invalid) {
          result.put("status", "ERROR");
          result.put("detail", invalid.getMessage());
          error++;
          configFailure = true;
          log.append("ERROR ").append(entry.path("title").asText()).append(": configuration invalid\n");
        } catch (RuntimeException failure) {
          result.put("status", "ERROR");
          result.put("detail", "Request could not be executed");
          error++;
          log.append("ERROR ").append(entry.path("title").asText()).append(": request execution failed\n");
        }
        results.add(result);
      }

      var counts = run.putObject("counts");
      counts.put("pass", pass);
      counts.put("fail", fail);
      counts.put("error", error);
      if (fail > 0) {
        finish(run, "FAIL", "TEST_FAILURE", actor, log, pass + " passed, " + fail + " failed, " + error + " error(s)");
      } else if (error > 0) {
        finish(run, "ERROR", configFailure ? "CONFIGURATION_FAILURE" : "INFRASTRUCTURE_FAILURE", actor, log,
            pass + " passed, " + error + " error(s)");
      } else {
        finish(run, "PASS", null, actor, log, pass + " passed");
      }
    } catch (RuntimeException | IOException failure) {
      try {
        run = reload(runId);
        if (!BranchRunService.TERMINAL.contains(run.path("status").asText())) {
          finish(run, "ERROR", "INFRASTRUCTURE_FAILURE", actor, log,
              "Runner failure: " + redact(String.valueOf(failure.getMessage()), secrets));
        }
      } catch (RuntimeException ignored) {
        // Nothing more can be persisted; the lease reaper will recover the run.
      }
    } finally {
      if (serviceProcess != null) serviceProcess.descendants().forEach(ProcessHandle::destroyForcibly);
      if (serviceProcess != null) serviceProcess.destroyForcibly();
      if (workspace != null) deleteQuietly(workspace);
    }
  }

  private record CaseOutcome(String status, int expectedStatus, int observedStatus, String detail) {}

  private static class ConfigException extends IllegalArgumentException {
    ConfigException(String message) { super(message); }
  }

  private CaseOutcome executeCase(String caseId, com.fasterxml.jackson.databind.JsonNode input,
      String baseUrlOverride, String actor, Set<String> secrets) {
    var testCase = store.get("tests", caseId);
    var request = (ObjectNode) testCase.path("request").deepCopy();
    var environment = input.path("environment");
    var variables = new java.util.HashMap<String, String>();
    environment.fields().forEachRemaining(field -> variables.put(field.getKey(), field.getValue().asText()));
    if (!baseUrlOverride.isBlank()) variables.put("baseUrl", baseUrlOverride);

    int expected = testCase.path("expectedStatus").asInt();
    if (expected < 100 || expected > 599) {
      throw new ConfigException("Set an expected HTTP status between 100 and 599 before running");
    }
    for (String key : List.of("url", "body")) {
      request.put(key, substitute(request.path(key).asText(), variables));
    }
    var headers = request.path("headers");
    if (headers.isObject()) {
      List<String> names = new ArrayList<>();
      headers.fieldNames().forEachRemaining(names::add);
      for (String name : names) {
        ((ObjectNode) headers).put(name, substitute(headers.path(name).asText(), variables));
      }
    }
    if (environment.has("environmentId")) request.put("environmentId", environment.path("environmentId").asText());
    if (environment.has("globalProfileId")) request.put("globalProfileId", environment.path("globalProfileId").asText());
    if (!request.has("environmentId") && !request.has("globalProfileId")
        && request.toString().matches("(?s).*\\{\\{[^}]+\\}\\}.*")) {
      throw new ConfigException("Resolve all request variables before execution");
    }
    var response = requests.send(request, actor, "branch-run");
    int observed = response.path("status").asInt();
    boolean statusOk = observed == expected;
    boolean bodyOk = response.path("body").asText().contains(testCase.path("expectedBodyContains").asText());
    String detail = statusOk && bodyOk ? ""
        : "expected status " + expected + (bodyOk ? "" : " and body content") + ", observed " + observed;
    return new CaseOutcome(statusOk && bodyOk ? "PASS" : "FAIL", expected, observed, detail);
  }

  private static String substitute(String value, Map<String, String> variables) {
    for (var entry : variables.entrySet()) {
      value = value.replace("{{" + entry.getKey() + "}}", entry.getValue());
    }
    return value;
  }

  /** Materializes the commit into a fresh clone. The source checkout is never modified. */
  private void materialize(Path root, String commitSha, Path target, StringBuffer log) {
    git(log, null, "clone", "--no-checkout", "--shared", root.toString(), target.toString());
    git(log, target, "checkout", "--detach", commitSha);
    log.append("Materialized ").append(commitSha, 0, Math.min(12, commitSha.length())).append(" in an isolated clone\n");
  }

  private void git(StringBuffer log, Path directory, String... arguments) {
    runProcess(command("git", arguments), directory, log, 300,
        "Git could not materialize the resolved commit");
  }

  private static List<String> command(String tool, String... arguments) {
    var command = new ArrayList<String>();
    command.add(tool);
    command.addAll(List.of(arguments));
    return command;
  }

  private int runCommand(String shell, Path directory, StringBuffer log, long timeoutSeconds) {
    boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
    List<String> command = windows
        ? List.of("cmd.exe", "/c", shell)
        : List.of("/bin/sh", "-c", shell);
    return runProcess(command, directory, log, Math.min(Math.max(timeoutSeconds, 1), 1800),
        "Command execution failed");
  }

  private int runProcess(List<String> command, Path directory, StringBuffer log, long timeoutSeconds, String error) {
    Process process = null;
    try {
      var builder = new ProcessBuilder(command).redirectErrorStream(true);
      if (directory != null) builder.directory(directory.toFile());
      process = builder.start();
      String output;
      try (InputStream stream = process.getInputStream()) {
        output = new String(stream.readNBytes(100_000), StandardCharsets.UTF_8);
      }
      if (!process.waitFor(Math.max(timeoutSeconds, 1), TimeUnit.SECONDS)) {
        process.destroyForcibly();
        throw new IllegalStateException(error + ": timed out");
      }
      appendOutput(log, output);
      return process.exitValue();
    } catch (IOException failure) {
      throw new IllegalStateException(error, failure);
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(error, failure);
    } finally {
      if (process != null && process.isAlive()) process.destroyForcibly();
    }
  }

  private Process spawn(String shell, Path directory, StringBuffer log) {
    boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
    List<String> command = windows ? List.of("cmd.exe", "/c", shell) : List.of("/bin/sh", "-c", shell);
    try {
      Process process = new ProcessBuilder(command)
          .directory(directory.toFile())
          .redirectErrorStream(true)
          .start();
      // Drain service output into the redacted run log so startup failures stay visible.
      Thread gobbler = new Thread(() -> {
        // Drained into the run log through a synchronized buffer; merged at persist time.
        try (InputStream stream = process.getInputStream()) {
          byte[] buffer = new byte[4096];
          int read;
          while ((read = stream.read(buffer)) != -1) {
            synchronized (log) {
              if (log.length() < 150000) {
                log.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
              }
            }
          }
        } catch (IOException ignored) {
        }
      });
      gobbler.setDaemon(true);
      gobbler.start();
      return process;
    } catch (IOException failure) {
      throw new IllegalStateException("The service start command could not be launched", failure);
    }
  }

  private boolean waitForHealth(String healthUrl, Process process, Instant deadline, StringBuffer log) {
    URI uri;
    try {
      uri = URI.create(healthUrl);
      if (!Set.of("http", "https").contains(uri.getScheme())) return false;
    } catch (RuntimeException invalid) {
      return false;
    }
    while (Instant.now().isBefore(deadline)) {
      if (!process.isAlive()) {
        log.append("Service process exited before becoming healthy\n");
        return false;
      }
      try {
        var connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(2000);
        connection.setInstanceFollowRedirects(false);
        int status = connection.getResponseCode();
        connection.disconnect();
        if (status >= 200 && status < 500) {
          log.append("Service healthy at the configured URL\n");
          return true;
        }
      } catch (IOException ignored) {
        // Not up yet.
      }
      try {
        Thread.sleep(500);
      } catch (InterruptedException failure) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
  }

  private boolean cancelled(String runId) {
    try {
      return reload(runId).path("cancelRequested").asBoolean();
    } catch (RuntimeException missing) {
      return true;
    }
  }

  private ObjectNode reload(String runId) {
    return store.get(BranchRunService.KIND, runId);
  }

  private void status(ObjectNode run, String status, String actor, StringBuffer log, String line) {
    log.append(line).append('\n');
    persist(run, status, null, actor, log, null);
  }

  private void finish(ObjectNode run, String status, String failureType, String actor, StringBuffer log, String summary) {
    if (summary != null) log.append(summary).append('\n');
    persist(run, status, failureType, actor, log, Instant.now().toString());
  }

  /**
   * Saves progress. If the record was concurrently cancelled, the cancel flag is
   * preserved; execution observes it at the next case boundary.
   */
  private void persist(ObjectNode run, String status, String failureType, String actor,
      StringBuffer log, String finishedAt) {
    try {
      ObjectNode latest = reload(run.path("id").asText());
      latest.put("status", status);
      if (failureType != null) latest.put("failureType", failureType);
      if (finishedAt != null) {
        latest.put("finishedAt", finishedAt);
        latest.remove("leaseOwner");
        latest.remove("leaseExpiresAt");
      }
      if (run.path("results").isArray() && run.path("results").size() > 0) {
        latest.set("results", run.path("results").deepCopy());
        if (run.path("counts").isObject()) latest.set("counts", run.path("counts").deepCopy());
      }
      latest.put("log", redact(log.toString(), secrets(run)));
      store.save(BranchRunService.KIND, latest, actor);
      run.put("revision", latest.path("revision").asInt());
    } catch (RuntimeException conflict) {
      // A concurrent state transition (cancel/delete) wins; execution checks it later.
    }
  }

  /** Collects sensitive values that must never appear in logs: environment values and header credentials. */
  private Set<String> secrets(ObjectNode run) {
    var secrets = new LinkedHashSet<String>();
    var environment = run.path("input").path("environment");
    environment.fields().forEachRemaining(field -> {
      String value = field.getValue().asText();
      if (value.length() >= 4 && !value.contains("{{")) secrets.add(value);
    });
    return secrets;
  }

  static String redact(String text, Set<String> secrets) {
    if (text == null) return "";
    String redacted = text.replaceAll("(?i)(authorization:?\\s*(?:bearer|basic|dpop)?\\s*)\\S+", "$1***");
    for (String secret : secrets) {
      redacted = redacted.replace(secret, "***");
    }
    return redacted;
  }

  private static void appendOutput(StringBuffer log, String output) {
    if (output == null || output.isBlank()) return;
    String trimmed = output.strip();
    if (trimmed.length() > 4000) trimmed = trimmed.substring(trimmed.length() - 4000);
    log.append(trimmed).append('\n');
  }

  private static String abbreviate(String command) {
    return command.length() > 120 ? command.substring(0, 120) + "…" : command;
  }

  private static void deleteQuietly(Path directory) {
    try (var stream = Files.walk(directory)) {
      stream.sorted(Comparator.reverseOrder()).forEach(path -> {
        try {
          Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
      });
    } catch (IOException ignored) {
    }
  }
}
