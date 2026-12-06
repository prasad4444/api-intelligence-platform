package com.apiintel.repository;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Bounded, non-persisted discovery of Git checkouts below a user-selected folder. */
@Service
public class LocalGitDiscoveryService {
  private static final int MAX_DEPTH = 5;
  private static final int MAX_DIRECTORIES = 750;
  private static final int MAX_RESULTS = 100;

  public record DiscoveredCheckout(String canonicalPath, String label, boolean linkedWorktree) {}
  public record DiscoveryResult(String selectedPath, List<DiscoveredCheckout> checkouts,
      int scannedDirectories, boolean truncated) {}

  public DiscoveryResult discover(String input) {
    if (input == null || input.isBlank() || input.length() > 1024) {
      throw new IllegalArgumentException("Choose an existing folder to scan");
    }
    final Path selected;
    try {
      selected = Path.of(input).toRealPath();
    } catch (IOException failure) {
      throw new IllegalArgumentException("The selected folder is unavailable");
    }
    if (!Files.isDirectory(selected)) throw new IllegalArgumentException("Choose an existing folder");

    Map<String, DiscoveredCheckout> found = new LinkedHashMap<>();
    addCheckoutAtOrAbove(selected, found);
    int[] scanned = new int[1];
    boolean[] truncated = new boolean[1];
    try {
      Files.walkFileTree(selected, java.util.EnumSet.noneOf(java.nio.file.FileVisitOption.class), MAX_DEPTH,
          new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
              if (++scanned[0] > MAX_DIRECTORIES || found.size() >= MAX_RESULTS) {
                truncated[0] = true;
                return FileVisitResult.TERMINATE;
              }
              if (!directory.equals(selected) && Files.exists(directory.resolve(".git"))) {
                addCheckout(directory, found);
                return FileVisitResult.SKIP_SUBTREE;
              }
              return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException failure) {
              return FileVisitResult.SKIP_SUBTREE;
            }
          });
    } catch (IOException failure) {
      throw new IllegalArgumentException("The selected folder could not be scanned completely");
    }
    return new DiscoveryResult(selected.toString(), List.copyOf(found.values()), scanned[0], truncated[0]);
  }

  private static void addCheckoutAtOrAbove(Path selected, Map<String, DiscoveredCheckout> found) {
    var top = GitProcess.run(selected, 4096, Duration.ofSeconds(10), "rev-parse", "--show-toplevel");
    if (top.exitCode() != 0 || top.output().isBlank()) return;
    try {
      addCheckout(Path.of(top.output().strip()).toRealPath(), found);
    } catch (IOException ignored) {
      // An unreadable enclosing checkout is simply not discoverable.
    }
  }

  private static void addCheckout(Path candidate, Map<String, DiscoveredCheckout> found) {
    try {
      Path root = RepositoryRootService.canonicalGitRoot(candidate.toString());
      boolean linkedWorktree = Files.isRegularFile(root.resolve(".git"));
      String label = root.getFileName() == null ? root.toString() : root.getFileName().toString();
      found.putIfAbsent(root.toString(), new DiscoveredCheckout(root.toString(), label, linkedWorktree));
    } catch (IllegalArgumentException ignored) {
      // Bare folders, inaccessible checkouts and invalid repositories are intentionally skipped.
    }
  }
}
