package com.apiintel.repository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Bounded native Git invocation. Arguments are never evaluated by a shell. */
public final class GitProcess {
  private GitProcess() {}

  public record Result(int exitCode, String output, boolean truncated) {
    public String redactedOutput() {
      return redact(output);
    }
  }

  public static Result run(Path root, int outputLimit, Duration timeout, String... arguments) {
    var command = new ArrayList<>(List.of("git", "--literal-pathspecs", "-C", root.toString()));
    command.addAll(List.of(arguments));
    var builder = new ProcessBuilder(command).redirectErrorStream(true);
    builder.environment().put("GIT_TERMINAL_PROMPT", "0");
    builder.environment().put("GCM_INTERACTIVE", "Never");
    builder.environment().remove("GIT_DIR");
    builder.environment().remove("GIT_WORK_TREE");
    Process process = null;
    try {
      process = builder.start();
      process.getOutputStream().close();
      var output = process.getInputStream();
      var reader = new FutureTask<>(() -> {
        try (output) { return output.readNBytes(outputLimit + 1); }
      });
      var thread = new Thread(reader, "git-process-output");
      thread.setDaemon(true);
      thread.start();
      byte[] data = reader.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
      boolean truncated = data.length > outputLimit;
      if (!truncated && (!process.waitFor(1, TimeUnit.SECONDS) || process.exitValue() != 0)) {
        return new Result(process.isAlive() ? -1 : process.exitValue(),
            new String(data, StandardCharsets.UTF_8), false);
      }
      if (truncated) return new Result(process.isAlive() ? -1 : process.exitValue(), "", true);
      return new Result(0, new String(data, StandardCharsets.UTF_8), false);
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      return new Result(-1, "Git operation interrupted", false);
    } catch (IOException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
      return new Result(-1, "Git could not run or timed out", false);
    } finally {
      if (process != null && process.isAlive()) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
      }
    }
  }

  public static String require(Path root, int outputLimit, Duration timeout, String... arguments) {
    Result result = run(root, outputLimit, timeout, arguments);
    if (result.exitCode() != 0 || result.truncated()) {
      throw new IllegalArgumentException(result.truncated()
          ? "Git output exceeds the supported size"
          : "Git operation failed: " + result.redactedOutput().strip());
    }
    return result.output();
  }

  public static String redact(String output) {
    if (output == null) return "";
    return output
        .replaceAll("(?i)(https?://)([^/\s:@]+):([^/\s@]+)@", "$1***:***@")
        .replaceAll("(?i)(authorization:\s*[^\s]+)\s+[^\s]+", "$1 ***")
        .replaceAll("(?i)(token=)[^\s&]+", "$1***")
        .replaceAll("(?i)(password=)[^\s&]+", "$1***");
  }
}
