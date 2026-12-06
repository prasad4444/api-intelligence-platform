package com.apiintel.repository;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalGitDiscoveryServiceTest {
  @TempDir Path workspace;
  private final LocalGitDiscoveryService discovery = new LocalGitDiscoveryService();

  @Test
  void discoversZeroOneAndMultipleRepositories() throws Exception {
    Path parent = Files.createDirectories(workspace.resolve("parent"));
    assertTrue(discovery.discover(parent.toString()).checkouts().isEmpty());

    Path one = Files.createDirectories(parent.resolve("one"));
    git(one, "init", "-b", "main");
    var single = discovery.discover(parent.toString());
    assertEquals(List.of(canonical(one)), single.checkouts().stream().map(LocalGitDiscoveryService.DiscoveredCheckout::canonicalPath).toList());

    Path two = Files.createDirectories(parent.resolve("nested").resolve("two"));
    git(two, "init", "-b", "main");
    var multiple = discovery.discover(parent.toString());
    assertEquals(2, multiple.checkouts().size());
    assertTrue(multiple.checkouts().stream().anyMatch(item -> item.canonicalPath().equals(canonical(two))));
  }

  @Test
  void discoversLinkedWorktreesAndSkipsEscapingSymlinks() throws Exception {
    Path origin = Files.createDirectories(workspace.resolve("origin-checkout"));
    git(origin, "init", "-b", "main");
    git(origin, "config", "user.name", "Fixture");
    git(origin, "config", "user.email", "fixture@example.test");
    Files.writeString(origin.resolve("a.txt"), "one");
    git(origin, "add", "a.txt");
    git(origin, "commit", "-m", "initial");

    Path parent = Files.createDirectories(workspace.resolve("scan"));
    Path worktree = workspace.resolve("linked-worktree");
    git(origin, "worktree", "add", "-b", "worktree-branch", worktree.toString());
    Files.createDirectories(parent.resolve("container"));
    // Move nothing into the scan root: a checkout outside the selected folder must not appear merely because it exists.
    var outside = discovery.discover(parent.toString());
    assertTrue(outside.checkouts().isEmpty());

    Path symlink = parent.resolve("escaping-link");
    boolean linked = false;
    try {
      Files.createSymbolicLink(symlink, worktree);
      linked = true;
    } catch (UnsupportedOperationException | java.io.IOException | SecurityException ignored) {
      // Windows test accounts may not have symlink privilege; the no-follow behavior is still bounded by not following links.
    }
    var result = discovery.discover(parent.toString());
    if (linked) {
      assertTrue(result.checkouts().stream().noneMatch(item -> item.canonicalPath().equals(canonical(worktree))));
    }

    var direct = discovery.discover(worktree.toString());
    assertEquals(1, direct.checkouts().size());
    assertTrue(direct.checkouts().get(0).linkedWorktree());
    assertEquals(canonical(worktree), direct.checkouts().get(0).canonicalPath());
  }

  private static String canonical(Path path) {
    try {
      return path.toRealPath().toString();
    } catch (java.io.IOException failure) {
      throw new IllegalStateException(failure);
    }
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
