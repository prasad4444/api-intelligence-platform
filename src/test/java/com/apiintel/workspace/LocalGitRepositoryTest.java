package com.apiintel.workspace;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.apiintel.integrations.IntegrationService;
import com.apiintel.store.RecordStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalGitRepositoryTest {

  @TempDir Path workspace;

  @Test
  void fetchesRemoteBranchesAndExportsCommittedSourceWithoutChangingTheCheckout() throws Exception {
    Path origin = Files.createDirectory(workspace.resolve("origin"));
    git(origin, "init", "-b", "main");
    git(origin, "config", "user.name", "Fixture");
    git(origin, "config", "user.email", "fixture@example.test");
    Path controller = origin.resolve("Api.java");
    Files.writeString(controller, "@RestController class Api { @GetMapping(\"/old\") void old() {} }");
    git(origin, "add", "Api.java");
    git(origin, "commit", "-m", "Initial source");

    git(workspace, "clone", origin.toString(), "checkout");
    Path checkout = workspace.resolve("checkout");
    Files.writeString(checkout.resolve("Api.java"), "uncommitted changes");
    git(origin, "switch", "-c", "feature/api");
    Files.writeString(controller, "@RestController class Api { @GetMapping(\"/new\") void latest() {} }");
    git(origin, "commit", "-am", "Feature branch");

    var repository = new LocalGitRepository(checkout.toString(), true);
    try {
      repository.scheduleFetch();
      assertTimeoutPreemptively(Duration.ofSeconds(15), () -> {
        while (repository.repository().fetch().lastSuccess() == null) {
          assertNull(repository.repository().fetch().error());
          Thread.sleep(50);
        }
      });
      String feature = "refs/remotes/origin/feature/api";
      assertTrue(repository.repository().branches().stream().anyMatch(branch -> branch.ref().equals(feature)));
      assertEquals("main", git(checkout, "branch", "--show-current"));
      assertEquals("uncommitted changes", Files.readString(checkout.resolve("Api.java")));
      assertThrows(IllegalArgumentException.class, () -> repository.read("HEAD:Api.java", "Api.java", 2048, null));
      assertThrows(IllegalArgumentException.class, () -> repository.read(feature, "Api.java", 5, null));

      var root = repository.browse(feature, "", 4096);
      assertEquals("Api.java", root.entries().get(0).path());
      assertEquals("Feature branch", root.history().get(0).subject());
      var file = repository.browse(feature, "Api.java", 4096);
      assertTrue(file.content().contains("/new"));
      assertEquals(root.commit(), file.commit());
      assertThrows(IllegalArgumentException.class,
          () -> repository.read(feature, "Api.java", 4096, "older-commit"));

      var endpoint = new GitHubCollectionController(mock(IntegrationService.class),
          new SpecService(mock(RecordStore.class)), repository, mock(LocalCheckoutRepositoryAccessService.class));
    var admin = mock(org.springframework.security.core.Authentication.class);
    org.mockito.Mockito.doReturn(java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN")))
        .when(admin).getAuthorities();
      var exported = endpoint.localCollection(new GitHubCollectionController.LocalSource(feature, "Api.java"), admin);
      assertEquals("{{baseUrl}}/new", exported.at("/item/0/request/url").asText());
      assertThrows(IllegalArgumentException.class, () -> endpoint.localCollection(
          new GitHubCollectionController.LocalSource(feature, "../Api.java"), admin));
    } finally {
      repository.shutdown();
    }
  }

  private static String git(Path directory, String... args) throws Exception {
    var command = new java.util.ArrayList<>(java.util.List.of("git", "-C", directory.toString()));
    command.addAll(java.util.List.of(args));
    var process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    assertEquals(0, process.waitFor(), output);
    return output.strip();
  }
}
