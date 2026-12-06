package com.apiintel.repository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.apiintel.store.RecordStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalGitWorkingTreeServiceTest {
  @TempDir Path workspace;
  private final Principal developer = () -> "developer";

  @Test
  void stagesExactFilesCommitsAndPushesToFixtureRemote() throws Exception {
    Path repo = repository("repo");
    Path remote = workspace.resolve("remote.git");
    git(workspace, "init", "--bare", "-b", "main", remote.toString());
    git(repo, "remote", "add", "origin", remote.toRealPath().toString());
    var service = service(repo);

    Files.writeString(repo.resolve("changed.txt"), "one\n");
    var initial = service.status("root-1", developer);
    assertEquals("main", initial.branch());
    assertFalse(initial.detached());
    assertTrue(initial.changes().stream().anyMatch(item -> item.path().equals("changed.txt") && item.unstaged()));
    assertTrue(initial.pushRemote().isEmpty(), "a branch without upstream must not infer a destination");

    assertThrows(IllegalArgumentException.class, () -> service.push("root-1", "", "", initial.head(), developer));

    var staged = service.stage("root-1", List.of("changed.txt"), developer);
    assertEquals(List.of("changed.txt"), staged.stagedFiles());
    assertTrue(staged.stagedDiffStat().contains("changed.txt"));

    assertThrows(IllegalArgumentException.class,
        () -> service.commit("root-1", "bad stale head", "0000000000000000000000000000000000000000", developer));
    var committed = service.commit("root-1", "fixture change", staged.head(), developer);
    assertNotEquals(staged.head(), committed.head());
    assertTrue(committed.changes().isEmpty());

    var pushed = service.push("root-1", "origin", "main", committed.head(), developer);
    assertEquals(committed.head(), git(workspace, "--git-dir", remote.toString(), "rev-parse", "refs/heads/main"));
    assertEquals(committed.head(), pushed.head());
  }

  @Test
  void rejectedPushIsReportedWithoutChangingBranchOrWorktree() throws Exception {
    Path repo = repository("repo");
    Path remote = workspace.resolve("remote.git");
    git(workspace, "init", "--bare", "-b", "main", remote.toString());
    git(repo, "remote", "add", "origin", remote.toRealPath().toString());
    var service = service(repo);

    var first = service.status("root-1", developer);
    service.push("root-1", "origin", "main", first.head(), developer);

    Path other = workspace.resolve("otherclone");
    git(workspace, "clone", remote.toRealPath().toString(), other.toString());
    git(other, "config", "user.name", "Other");
    git(other, "config", "user.email", "other@example.test");
    Files.writeString(other.resolve("remote.txt"), "remote\n");
    git(other, "add", "remote.txt");
    git(other, "commit", "-m", "remote advance");
    git(other, "push", "origin", "HEAD:refs/heads/main");

    Files.writeString(repo.resolve("local.txt"), "local\n");
    var changed = service.stage("root-1", List.of("local.txt"), developer);
    var committed = service.commit("root-1", "local advance", changed.head(), developer);
    String branchBefore = git(repo, "branch", "--show-current");
    assertThrows(IllegalArgumentException.class,
        () -> service.push("root-1", "origin", "main", committed.head(), developer));
    assertEquals(branchBefore, git(repo, "branch", "--show-current"));
    assertEquals(committed.head(), git(repo, "rev-parse", "HEAD"));
  }

  @Test
  void redactsRemoteCredentialsAndRejectsUnsafePaths() throws Exception {
    Path repo = repository("repo");
    git(repo, "remote", "add", "secure", "https://user:secret-token@example.test/org/repo.git");
    var service = service(repo);
    var status = service.status("root-1", developer);
    String url = status.remotes().stream().filter(item -> item.name().equals("secure")).findFirst().orElseThrow().url();
    assertFalse(url.contains("secret-token"));
    assertTrue(url.contains("***:***@example.test"));

    Files.writeString(repo.resolve("changed.txt"), "one\n");
    assertThrows(IllegalArgumentException.class, () -> service.stage("root-1", List.of("../changed.txt"), developer));
    assertThrows(IllegalArgumentException.class, () -> service.stage("root-1", List.of("missing.txt"), developer));
  }

  private LocalGitWorkingTreeService service(Path repo) {
    RepositoryRootService roots = mock(RepositoryRootService.class);
    when(roots.authorize(eq("root-1"), any())).thenAnswer(ignored -> repo);
    RecordStore store = mock(RecordStore.class);
    return new LocalGitWorkingTreeService(roots, store);
  }

  private Path repository(String name) throws Exception {
    Path repo = Files.createDirectories(workspace.resolve(name));
    git(repo, "init", "-b", "main");
    git(repo, "config", "user.name", "Fixture");
    git(repo, "config", "user.email", "fixture@example.test");
    Files.writeString(repo.resolve("README.md"), "fixture\n");
    git(repo, "add", "README.md");
    git(repo, "commit", "-m", "initial");
    return repo;
  }

  private static String git(Path directory, String... args) throws Exception {
    var command = new java.util.ArrayList<>(List.of("git", "-C", directory.toString()));
    command.addAll(List.of(args));
    var process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    assertEquals(0, process.waitFor(), output);
    return output.strip();
  }
}
