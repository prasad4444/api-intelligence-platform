package com.apiintel.workspace;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class LocalGitRepository {
  private final String directory;
  private final boolean automaticFetch;
  private final java.util.concurrent.ExecutorService fetcher = Executors.newSingleThreadExecutor(task -> {
    var thread = new Thread(task, "local-git-fetch");
    thread.setDaemon(true);
    return thread;
  });
  private boolean fetching;
  private volatile FetchStatus fetchStatus = new FetchStatus(null, null);

  public record Branch(String ref, String label) {}
  public record FetchStatus(Instant lastSuccess, String error) {}
  public record Repository(boolean configured, boolean automaticFetch, FetchStatus fetch, List<Branch> branches) {}

  public LocalGitRepository(
      @Value("${GITHUB_LOCAL_REPOSITORY:}") String directory,
      @Value("${GITHUB_LOCAL_AUTO_FETCH:true}") boolean automaticFetch) {
    this.directory = directory.strip();
    this.automaticFetch = automaticFetch;
  }

  public Repository repository() {
    if (directory.isEmpty()) return new Repository(false, automaticFetch, fetchStatus, List.of());
    Path root = root();
    return new Repository(true, automaticFetch, fetchStatus, branches(root));
  }

  public List<Branch> branches(Path root) {
    return text(root, 256 * 1024, "for-each-ref", "--format=%(refname)", "refs/heads", "refs/remotes/origin")
        .lines().filter(ref -> !ref.equals("refs/remotes/origin/HEAD"))
        .map(ref -> new Branch(ref, ref.startsWith("refs/heads/")
            ? ref.substring("refs/heads/".length()) + " (local)"
            : ref.substring("refs/remotes/".length())))
        .toList();
  }

  public record Entry(String name, String path, String type) {}
  public record Commit(String sha, String date, String subject) {}
  public record Browse(String commit, String path, List<Entry> entries, String content, List<Commit> history) {}
  private record TreeEntry(String mode, String type, String object, String name) {
    boolean regularFile() {
      return type.equals("blob") && Set.of("100644", "100755").contains(mode);
    }
  }

  public Browse browse(String ref, String path, int maxBytes) {
    return browse(root(), ref, path, maxBytes);
  }

  public Browse browse(Path root, String ref, String path, int maxBytes) {
    String commit = resolveBranch(root, ref);
    TreeEntry entry = path.isEmpty() ? null : findEntry(root, commit, path);
    List<Entry> entries = List.of();
    String content = null;
    if (entry == null || entry.type().equals("tree")) {
      String prefix = path.isEmpty() ? "" : path + "/";
      String object = entry == null ? commit : entry.object();
      entries = treeEntries(text(root, 512 * 1024, "ls-tree", "-z", object)).stream()
          .map(item -> new Entry(item.name(), prefix + item.name(),
              item.type().equals("tree") ? "directory" : item.regularFile() ? "file" : "unsupported"))
          .toList();
    } else {
      content = readBlob(root, entry, maxBytes);
    }
    var command = new ArrayList<>(List.of("log", "-25", "--format=%H%x09%as%x09%s", commit, "--"));
    if (!path.isEmpty()) command.add(path);
    List<Commit> history = text(root, 256 * 1024, command.toArray(String[]::new)).lines()
        .map(line -> line.split("\t", 3)).filter(fields -> fields.length == 3)
        .map(fields -> new Commit(fields[0], fields[1], fields[2])).toList();
    return new Browse(commit, path, entries, content, history);
  }

  public String read(String ref, String path, int maxBytes, String expectedCommit) {
    return read(root(), ref, path, maxBytes, expectedCommit);
  }

  public String read(Path root, String ref, String path, int maxBytes, String expectedCommit) {
    String commit = resolveBranch(root, ref);
    if (expectedCommit != null && !expectedCommit.equals(commit)) {
      throw new IllegalArgumentException("The branch moved. Refresh the file before generating exports");
    }
    return readBlob(root, findEntry(root, commit, path), maxBytes);
  }

  public String resolve(Path root, String ref) {
    return resolveBranch(root, ref);
  }

  private static String resolveBranch(Path root, String ref) {
    if (!ref.startsWith("refs/heads/") && !ref.startsWith("refs/remotes/origin/")) {
      throw new IllegalArgumentException("Choose a branch from the configured Git repository");
    }
    String commit = text(root, 128, "show-ref", "--verify", "--hash", ref).strip();
    if (!objectId(commit)) throw new IllegalArgumentException("Choose an existing Git branch");
    return commit;
  }

  private static TreeEntry findEntry(Path root, String commit, String path) {
    return treeEntries(text(root, 4096, "ls-tree", "-z", commit, "--", path)).stream()
        .filter(entry -> entry.name().equals(path)).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("The selected path is not tracked on this branch"));
  }

  private static List<TreeEntry> treeEntries(String tree) {
    var entries = new ArrayList<TreeEntry>();
    for (String line : tree.split("\u0000")) {
      if (line.isEmpty()) continue;
      int separator = line.indexOf('\t');
      String[] metadata = separator < 0 ? new String[0] : line.substring(0, separator).split(" ");
      if (metadata.length != 3 || !objectId(metadata[2])) {
        throw new IllegalArgumentException("Git returned invalid tree data");
      }
      entries.add(new TreeEntry(metadata[0], metadata[1], metadata[2], line.substring(separator + 1)));
    }
    return entries;
  }

  private static String readBlob(Path root, TreeEntry entry, int maxBytes) {
    if (!entry.regularFile()) throw new IllegalArgumentException("Choose a tracked regular file on the selected branch");
    if (Long.parseLong(text(root, 64, "cat-file", "-s", entry.object()).strip()) > maxBytes) {
      throw new IllegalArgumentException("Choose a file of 256 KiB or less");
    }
    return text(root, maxBytes, "cat-file", "blob", entry.object());
  }

  @Scheduled(initialDelay = 1000, fixedDelayString = "${GITHUB_LOCAL_FETCH_INTERVAL_MS:300000}")
  synchronized void scheduleFetch() {
    if (directory.isEmpty() || !automaticFetch || fetching) return;
    fetching = true;
    fetcher.execute(() -> {
      try {
        git(root(), 1024, "fetch", "--quiet", "--no-tags", "--no-recurse-submodules",
            "--no-auto-maintenance", "origin", "+refs/heads/*:refs/remotes/origin/*");
        fetchStatus = new FetchStatus(Instant.now(), null);
      } catch (IllegalArgumentException failure) {
        fetchStatus = new FetchStatus(fetchStatus.lastSuccess(),
            "Git fetch failed. Check access to origin and the credentials of the account running Developer Platform.");
      } finally {
        synchronized (this) { fetching = false; }
      }
    });
  }

  @PreDestroy
  public void shutdown() {
    fetcher.shutdownNow();
  }

  private Path root() {
    if (directory.isEmpty()) throw new IllegalArgumentException("Set GITHUB_LOCAL_REPOSITORY on the server");
    try {
      Path configured = Path.of(directory).toRealPath();
      Path topLevel = Path.of(text(configured, 4096, "rev-parse", "--show-toplevel").strip()).toRealPath();
      if (!configured.equals(topLevel)) {
        throw new IllegalArgumentException("Configure the root directory of a Git checkout");
      }
      return configured;
    } catch (IOException failure) {
      throw new IllegalArgumentException("The configured Git checkout is unavailable");
    }
  }

  private static boolean objectId(String value) {
    return value.matches("[0-9a-f]{40}|[0-9a-f]{64}");
  }

  private static String text(Path root, int limit, String... arguments) {
    return new String(git(root, limit, arguments), StandardCharsets.UTF_8);
  }

  private static byte[] git(Path root, int limit, String... arguments) {
    var command = new ArrayList<>(List.of("git", "--literal-pathspecs", "-C", root.toString()));
    command.addAll(List.of(arguments));
    var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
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
        try (output) { return output.readNBytes(limit + 1); }
      });
      var thread = new Thread(reader, "local-git-output");
      thread.setDaemon(true);
      thread.start();
      byte[] data = reader.get(30, TimeUnit.SECONDS);
      if (data.length > limit) throw new IllegalArgumentException("Git output exceeds the supported size");
      if (!process.waitFor(1, TimeUnit.SECONDS) || process.exitValue() != 0) {
        throw new IllegalArgumentException("Git could not read the configured repository, branch or file");
      }
      return data;
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new IllegalArgumentException("Git operation interrupted");
    } catch (IOException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
      throw new IllegalArgumentException("Git could not run. Check that Git is on PATH and the configured checkout is accessible");
    } finally {
      if (process != null && process.isAlive()) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
      }
    }
  }
}
