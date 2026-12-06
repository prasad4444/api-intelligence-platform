package com.apiintel.repository;

import com.apiintel.store.RecordStore;
import java.nio.file.Path;
import java.security.Principal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

/** Explicit native-Git write operations for an authorized checkout. Reads and writes never change branches. */
@Service
public class LocalGitWorkingTreeService {
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(20);
  private static final Duration WRITE_TIMEOUT = Duration.ofMinutes(2);
  private final RepositoryRootService roots;
  private final RecordStore store;

  public LocalGitWorkingTreeService(RepositoryRootService roots, RecordStore store) {
    this.roots = roots;
    this.store = store;
  }

  public record GitRemote(String name, String url) {}
  public record FileChange(String path, String indexStatus, String workTreeStatus, boolean staged, boolean unstaged) {}
  public record WorkingTreeStatus(String rootId, String branch, boolean detached, String head,
      String upstream, List<GitRemote> remotes, String pushRemote, String pushBranch,
      List<FileChange> changes, List<String> stagedFiles, String stagedDiffStat) {}

  public WorkingTreeStatus status(String rootId, Principal principal) {
    Path root = roots.authorize(rootId, principal);
    String branch = GitProcess.require(root, 1024, READ_TIMEOUT, "branch", "--show-current").strip();
    String head = GitProcess.require(root, 128, READ_TIMEOUT, "rev-parse", "HEAD").strip();
    var upstreamResult = GitProcess.run(root, 1024, READ_TIMEOUT,
        "rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}");
    String upstream = upstreamResult.exitCode() == 0 ? upstreamResult.output().strip() : "";
    List<GitRemote> remotes = GitProcess.require(root, 4096, READ_TIMEOUT, "remote").lines()
        .map(String::strip).filter(item -> !item.isEmpty()).sorted()
        .map(name -> new GitRemote(name, remoteUrl(root, name)))
        .toList();
    String pushRemote = "";
    String pushBranch = "";
    if (!upstream.isEmpty()) {
      var match = remotes.stream().map(GitRemote::name)
          .filter(name -> upstream.startsWith(name + "/"))
          .max(Comparator.comparingInt(String::length));
      if (match.isPresent()) {
        pushRemote = match.get();
        pushBranch = upstream.substring(pushRemote.length() + 1);
      }
    }
    List<FileChange> changes = changes(root);
    List<String> stagedFiles = changes.stream().filter(FileChange::staged).map(FileChange::path).sorted().toList();
    String stat = stagedFiles.isEmpty() ? "" : GitProcess.require(root, 32 * 1024, READ_TIMEOUT,
        "diff", "--cached", "--no-ext-diff", "--no-color", "--stat", "--");
    return new WorkingTreeStatus(rootId, branch, branch.isEmpty(), head, upstream, remotes,
        pushRemote, pushBranch, changes, stagedFiles, stat.strip());
  }

  public WorkingTreeStatus stage(String rootId, List<String> paths, Principal principal) {
    Path root = roots.authorize(rootId, principal);
    if (paths == null || paths.isEmpty() || paths.size() > 200) {
      throw new IllegalArgumentException("Choose between 1 and 200 files to stage");
    }
    var current = status(rootId, principal);
    var unstaged = current.changes().stream().filter(FileChange::unstaged).map(FileChange::path)
        .collect(java.util.stream.Collectors.toSet());
    var arguments = new ArrayList<String>();
    arguments.add("add");
    arguments.add("--");
    for (String raw : paths) {
      String path = validateRepositoryPath(raw);
      if (!unstaged.contains(path)) throw new IllegalArgumentException("Only exact changed files shown in the preview can be staged");
      arguments.add(path);
    }
    GitProcess.require(root, 8192, WRITE_TIMEOUT, arguments.toArray(String[]::new));
    store.audit(principal.getName(), "repository-stage", rootId + " (" + paths.size() + " files)");
    return status(rootId, principal);
  }

  public WorkingTreeStatus commit(String rootId, String message, String expectedHead, Principal principal) {
    Path root = roots.authorize(rootId, principal);
    var current = status(rootId, principal);
    requireCurrentHead(current, expectedHead);
    if (current.detached()) throw new IllegalArgumentException("Cannot commit while HEAD is detached. Choose a branch in your checkout first.");
    if (message == null || message.isBlank() || message.length() > 5000 || message.indexOf('\0') >= 0) {
      throw new IllegalArgumentException("Enter a commit message of 5000 characters or less");
    }
    if (current.stagedFiles().isEmpty()) throw new IllegalArgumentException("Stage at least one file before committing");
    GitProcess.require(root, 16 * 1024, WRITE_TIMEOUT, "commit", "-m", message);
    store.audit(principal.getName(), "repository-commit", rootId + " " + current.branch());
    return status(rootId, principal);
  }

  public WorkingTreeStatus push(String rootId, String remote, String branch, String expectedHead, Principal principal) {
    Path root = roots.authorize(rootId, principal);
    var current = status(rootId, principal);
    requireCurrentHead(current, expectedHead);
    if (current.detached()) throw new IllegalArgumentException("Cannot push while HEAD is detached. Choose a branch in your checkout first.");
    String destinationRemote = remote == null || remote.isBlank() ? current.pushRemote() : remote.strip();
    String destinationBranch = branch == null || branch.isBlank() ? current.pushBranch() : branch.strip();
    if (destinationRemote.isEmpty() || destinationBranch.isEmpty()) {
      throw new IllegalArgumentException("This branch has no upstream. Enter the exact remote and destination branch before pushing.");
    }
    boolean knownRemote = current.remotes().stream().anyMatch(item -> item.name().equals(destinationRemote));
    if (!knownRemote || !destinationRemote.matches("[A-Za-z0-9._-]{1,100}")) {
      throw new IllegalArgumentException("Choose a remote configured in this checkout");
    }
    validateBranchName(destinationBranch);
    GitProcess.require(root, 16 * 1024, WRITE_TIMEOUT,
        "push", "--porcelain", destinationRemote, "HEAD:refs/heads/" + destinationBranch);
    store.audit(principal.getName(), "repository-push", rootId + " " + destinationRemote + "/" + destinationBranch);
    return status(rootId, principal);
  }

  private static void requireCurrentHead(WorkingTreeStatus current, String expectedHead) {
    if (expectedHead == null || expectedHead.isBlank() || !expectedHead.equals(current.head())) {
      throw new IllegalArgumentException("The checkout changed after the preview. Refresh and review the exact files again.");
    }
  }

  private static List<FileChange> changes(Path root) {
    String output = GitProcess.require(root, 256 * 1024, READ_TIMEOUT,
        "status", "--porcelain=v1", "-z", "--no-renames", "--untracked-files=all");
    var changes = new ArrayList<FileChange>();
    for (String entry : output.split("\u0000", -1)) {
      if (entry.length() < 4) continue;
      String index = String.valueOf(entry.charAt(0));
      String worktree = String.valueOf(entry.charAt(1));
      String path = entry.substring(3);
      boolean untracked = index.equals("?");
      boolean staged = !untracked && !index.equals(" ");
      boolean unstaged = untracked || !worktree.equals(" ");
      changes.add(new FileChange(path, index, worktree, staged, unstaged));
    }
    return List.copyOf(changes);
  }

  private static String remoteUrl(Path root, String remote) {
    var result = GitProcess.run(root, 2048, READ_TIMEOUT, "remote", "get-url", remote);
    return result.exitCode() == 0 ? GitProcess.redact(result.output().strip()) : "";
  }

  private static String validateRepositoryPath(String path) {
    if (path == null || path.isBlank() || path.length() > 512 || path.indexOf('\0') >= 0
        || path.startsWith("/") || path.matches("^[A-Za-z]:[\\\\/].*")) {
      throw new IllegalArgumentException("Choose repository-relative files from the preview");
    }
    String normalized = path.replace('\\', '/');
    for (String segment : normalized.split("/")) {
      if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
        throw new IllegalArgumentException("Choose repository-relative files from the preview");
      }
    }
    return normalized;
  }

  private static void validateBranchName(String branch) {
    if (branch == null || branch.isBlank() || branch.length() > 200
        || !branch.chars().allMatch(ch -> ch > 32 && ch != 127)
        || branch.contains("..") || branch.contains("@{") || branch.startsWith("/") || branch.endsWith("/")
        || branch.endsWith(".lock") || branch.equals("@")) {
      throw new IllegalArgumentException("Enter a valid destination branch name");
    }
  }
}
