package com.apiintel.repository;

import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

/** Registers and authorizes canonical Git checkout roots on the machine running the application. */
@Service
public class RepositoryRootService {
  private final RecordStore store;
  private final List<Path> permittedRoots;

  @Autowired
  public RepositoryRootService(RecordStore store, @Value("${REPOSITORY_LOCAL_ROOTS:}") String permittedRoots) {
    this.store = store;
    this.permittedRoots = java.util.Arrays.stream(permittedRoots.split(","))
        .map(String::strip).filter(item -> !item.isEmpty()).map(item -> {
          try { return Path.of(item).toRealPath(); }
          catch (IOException failure) { throw new IllegalStateException("Configured repository root is unavailable: " + item); }
        }).toList();
  }

  RepositoryRootService(RecordStore store) {
    this(store, "");
  }

  public ObjectNode register(String label, String path, Principal principal) {
    Path root = canonicalGitRoot(path);
    requirePermitted(root, principal);
    var existing = store.list("repository-roots").stream()
        .filter(item -> item.path("canonicalPath").asText().equals(root.toString()))
        .filter(item -> item.path("owner").asText().equals(principal.getName()))
        .findFirst();
    if (existing.isPresent()) return existing.get();
    var record = store.parse("{}");
    record.put("label", label == null || label.isBlank() ? root.getFileName().toString() : label.strip());
    record.put("canonicalPath", root.toString());
    record.put("machine", machineName());
    record.put("registeredAt", Instant.now().toString());
    return store.save("repository-roots", record, principal.getName());
  }

  public List<ObjectNode> list(Principal principal) {
    return store.list("repository-roots").stream()
        .filter(item -> canAccess(item, principal))
        .toList();
  }

  public void delete(String rootId, Principal principal) {
    var record = store.get("repository-roots", rootId);
    if (!canAccess(record, principal)) {
      throw new IllegalArgumentException("You do not have access to this repository checkout");
    }
    store.delete("repository-roots", rootId, principal.getName());
  }

  public Path authorize(String rootId, Principal principal) {
    var record = store.get("repository-roots", rootId);
    if (!canAccess(record, principal)) {
      throw new IllegalArgumentException("You do not have access to this repository checkout");
    }
    Path root = canonicalGitRoot(record.path("canonicalPath").asText());
    requirePermitted(root, principal);
    return root;
  }

  private static String machineName() {
    try {
      String host = java.net.InetAddress.getLocalHost().getHostName();
      return host == null || host.isBlank() ? "application-server" : host;
    } catch (Exception failure) {
      return "application-server";
    }
  }

  private void requirePermitted(Path root, Principal principal) {
    if (permittedRoots.isEmpty()) {
      if (!isAdmin(principal)) {
        throw new IllegalArgumentException("No approved local repository roots are configured. An administrator must set REPOSITORY_LOCAL_ROOTS before developers register checkouts.");
      }
      return;
    }
    if (permittedRoots.stream().noneMatch(root::startsWith)) {
      throw new IllegalArgumentException("The checkout is outside the approved local repository roots");
    }
  }

  private static boolean isAdmin(Principal principal) {
    return principal instanceof Authentication auth && auth.getAuthorities().stream()
        .anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
  }

  private boolean canAccess(ObjectNode record, Principal principal) {
    if (principal == null) return false;
    if (isAdmin(principal)) return true;
    return principal.getName().equals(record.path("owner").asText());
  }

  /** Returns the canonical checkout root. Symlinks are resolved and the selected directory must be the worktree root. */
  public static Path canonicalGitRoot(String input) {
    if (input == null || input.isBlank() || input.length() > 1024) {
      throw new IllegalArgumentException("Enter a valid Git checkout path");
    }
    try {
      Path selected = Path.of(input).toRealPath();
      if (!Files.isDirectory(selected)) throw new IllegalArgumentException("Choose an existing folder");
      Path top = Path.of(git(selected, "rev-parse", "--show-toplevel").strip()).toRealPath();
      if (!selected.equals(top)) throw new IllegalArgumentException("Choose the root folder of a Git checkout");
      if (!Files.exists(selected.resolve(".git"))) throw new IllegalArgumentException("The selected folder is not a Git checkout");
      return selected;
    } catch (IOException failure) {
      throw new IllegalArgumentException("The selected Git checkout is unavailable");
    }
  }

  private static String git(Path root, String... arguments) {
    var command = new java.util.ArrayList<>(List.of("git", "--literal-pathspecs", "-C", root.toString()));
    command.addAll(List.of(arguments));
    Process process = null;
    try {
      process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
      process.getOutputStream().close();
      String output = new String(process.getInputStream().readNBytes(4096), java.nio.charset.StandardCharsets.UTF_8);
      if (!process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) || process.exitValue() != 0) {
        throw new IllegalArgumentException("The selected folder is not a readable Git checkout");
      }
      return output;
    } catch (IOException | InterruptedException failure) {
      if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
      throw new IllegalArgumentException("Git could not inspect the selected checkout");
    } finally {
      if (process != null && process.isAlive()) process.destroyForcibly();
    }
  }
}
