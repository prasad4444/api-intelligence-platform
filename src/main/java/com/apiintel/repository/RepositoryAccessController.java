package com.apiintel.repository;

import com.apiintel.workspace.LocalCheckoutRepositoryAccessService;
import com.apiintel.workspace.LocalGitRepository;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/repository")
@PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
public class RepositoryAccessController {
  private final RepositoryRootService roots;
  private final LocalCheckoutRepositoryAccessService local;

  public RepositoryAccessController(RepositoryRootService roots, LocalCheckoutRepositoryAccessService local) {
    this.roots = roots;
    this.local = local;
  }

  public record RootRequest(String label, String path) {}
  public record RefRequest(String rootId, String ref) {}
  public record BrowseRequest(String rootId, String ref, String path, String expectedCommit) {}

  @GetMapping("/roots")
  public List<ObjectNode> roots(Principal principal) {
    return roots.list(principal);
  }

  @DeleteMapping("/roots/{id}")
  public void delete(@PathVariable String id, Principal principal) {
    roots.delete(id, principal);
  }

  @PostMapping("/roots")
  public ObjectNode register(@RequestBody RootRequest input, Principal principal) {
    return roots.register(input.label(), input.path(), principal);
  }

  @PostMapping("/local/resolve")
  public ResolvedRevision resolve(@RequestBody RefRequest input, Principal principal) {
    return local.resolveLocalCheckout(input.rootId(), input.ref(), principal);
  }

  @PostMapping("/local/branches")
  public List<LocalGitRepository.Branch> branches(@RequestBody RefRequest input, Principal principal) {
    return local.branches(input.rootId(), principal);
  }

  @PostMapping("/local/browse")
  public LocalGitRepository.Browse browse(@RequestBody BrowseRequest input, Principal principal) {
    return local.browse(input.rootId(), input.ref(), input.path() == null ? "" : input.path(), 256 * 1024, principal);
  }
}
