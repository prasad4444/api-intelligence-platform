package com.apiintel.repository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.apiintel.store.RecordStore;
import com.apiintel.workspace.LocalCheckoutRepositoryAccessService;
import com.apiintel.workspace.LocalGitRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RepositorySourceFoundationTest {
  @TempDir Path workspace;
  private final ObjectMapper json = new ObjectMapper();

  @Test
  void canonicalizesGitRootAndRejectsBareFolder() throws Exception {
    Path repo = Files.createDirectory(workspace.resolve("repo"));
    git(repo, "init", "-b", "main");
    assertEquals(repo.toRealPath(), RepositoryRootService.canonicalGitRoot(repo.toString()));
    Path bare = Files.createDirectory(workspace.resolve("bare"));
    assertThrows(IllegalArgumentException.class, () -> RepositoryRootService.canonicalGitRoot(bare.toString()));
  }

  @Test
  void resolvedRevisionRequiresCommitSha() {
    assertThrows(IllegalArgumentException.class, () -> new ResolvedRevision(
        RepositorySourceType.LOCAL_CHECKOUT, "root", "repo", "refs/heads/main", "not-a-sha", Instant.now(), "dev"));
    var revision = new ResolvedRevision(RepositorySourceType.LOCAL_CHECKOUT, "root", "repo",
        "refs/heads/main", "0123456789012345678901234567890123456789", Instant.now(), "dev");
    assertEquals(RepositorySourceType.LOCAL_CHECKOUT, revision.sourceType());
  }

  @Test
  void approvedRootsConstrainNonAdminRegistration() throws Exception {
    Path allowed = Files.createDirectories(workspace.resolve("allowed"));
    Path outside = Files.createDirectories(workspace.resolve("outside"));
    git(outside, "init", "-b", "main");
    RecordStore store = mock(RecordStore.class);
    RepositoryRootService roots = new RepositoryRootService(store, allowed.toRealPath().toString());
    Principal developer = () -> "developer";
    assertThrows(IllegalArgumentException.class, () -> roots.register("outside", outside.toString(), developer));
  }

  @Test
  void localAccessIsOwnerScopedAndResolvesThroughAuthorizedRoot() throws Exception {
    Path repo = Files.createDirectory(workspace.resolve("repo"));
    git(repo, "init", "-b", "main");
    git(repo, "config", "user.name", "Fixture");
    git(repo, "config", "user.email", "fixture@example.test");
    Files.writeString(repo.resolve("a.txt"), "one");
    git(repo, "add", "a.txt");
    git(repo, "commit", "-m", "initial");
    String sha = git(repo, "rev-parse", "HEAD");

    RecordStore store = mock(RecordStore.class);
    ObjectMapper mapper = new ObjectMapper();
    var rootRecord = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.createObjectNode()
        .put("id", "root-1").put("owner", "developer").put("canonicalPath", repo.toRealPath().toString());
    when(store.get("repository-roots", "root-1")).thenReturn(rootRecord);

    RepositoryRootService roots = new RepositoryRootService(store, workspace.toRealPath().toString());
    LocalCheckoutRepositoryAccessService service = new LocalCheckoutRepositoryAccessService(
        roots, new LocalGitRepository("", false));
    Principal developer = () -> "developer";
    Principal other = () -> "other";

    var resolved = service.resolveLocalCheckout("root-1", "refs/heads/main", developer);
    assertEquals(sha, resolved.commitSha());
    assertEquals("developer", resolved.resolverUser());
    assertThrows(IllegalArgumentException.class, () -> service.resolveLocalCheckout("root-1", "refs/heads/main", other));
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
