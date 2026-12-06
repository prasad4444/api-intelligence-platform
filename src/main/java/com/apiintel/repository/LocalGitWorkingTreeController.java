package com.apiintel.repository;

import java.security.Principal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/repository/local")
@PreAuthorize("isAuthenticated()")
public class LocalGitWorkingTreeController {
  private final LocalGitDiscoveryService discovery;
  private final LocalGitWorkingTreeService workingTree;
  private final LocalFolderPickerService picker;

  public LocalGitWorkingTreeController(LocalGitDiscoveryService discovery, LocalGitWorkingTreeService workingTree,
      LocalFolderPickerService picker) {
    this.discovery = discovery;
    this.workingTree = workingTree;
    this.picker = picker;
  }

  public record DiscoverRequest(String path) {}
  public record RootOnlyRequest(String rootId) {}
  public record StageRequest(String rootId, List<String> paths) {}
  public record CommitRequest(String rootId, String message, String expectedHead) {}
  public record PushRequest(String rootId, String remote, String branch, String expectedHead) {}

  @PostMapping("/pick-folder")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public java.util.Map<String, String> pickFolder(Principal principal) {
    return java.util.Map.of("path", picker.pickFolder(principal));
  }

  @PostMapping("/discover")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public LocalGitDiscoveryService.DiscoveryResult discover(@RequestBody DiscoverRequest input) {
    return discovery.discover(input.path());
  }

  @PostMapping("/status")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public LocalGitWorkingTreeService.WorkingTreeStatus status(@RequestBody RootOnlyRequest input, Principal principal) {
    return workingTree.status(input.rootId(), principal);
  }

  @PostMapping("/stage")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER')")
  public LocalGitWorkingTreeService.WorkingTreeStatus stage(@RequestBody StageRequest input, Principal principal) {
    return workingTree.stage(input.rootId(), input.paths(), principal);
  }

  @PostMapping("/commit")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER')")
  public LocalGitWorkingTreeService.WorkingTreeStatus commit(@RequestBody CommitRequest input, Principal principal) {
    return workingTree.commit(input.rootId(), input.message(), input.expectedHead(), principal);
  }

  @PostMapping("/push")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER')")
  public LocalGitWorkingTreeService.WorkingTreeStatus push(@RequestBody PushRequest input, Principal principal) {
    return workingTree.push(input.rootId(), input.remote(), input.branch(), input.expectedHead(), principal);
  }
}
