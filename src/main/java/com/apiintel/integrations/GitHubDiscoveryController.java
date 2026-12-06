package com.apiintel.integrations;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Per-developer GitHub organization, repository, and branch discovery. */
@RestController
@RequestMapping("/api/discovery/github")
public class GitHubDiscoveryController {
  private final GitHubDiscoveryService service;

  public GitHubDiscoveryController(GitHubDiscoveryService service) {
    this.service = service;
  }

  @PostMapping("/organizations")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object organizations(@RequestBody Map<String, String> body, Principal principal) {
    return respond(() -> service.organizations(body.get("connectionId"), principal));
  }

  @PostMapping("/repositories")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object repositories(@RequestBody Map<String, String> body, Principal principal) {
    return respond(() -> service.repositories(body.get("connectionId"), body.get("organization"), principal));
  }

  @PostMapping("/branches")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object branches(@RequestBody Map<String, String> body, Principal principal) {
    return respond(() -> service.branches(body.get("connectionId"), body.get("repository"), principal));
  }

  private interface Query {
    ObjectNode run();
  }

  /** Discovery states are deliberate responses, not generic 400s, so the UI can guide the developer. */
  private Object respond(Query query) {
    try {
      return query.run();
    } catch (GitHubDiscoveryService.DiscoveryFailure failure) {
      var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
      var body = mapper.createObjectNode();
      body.put("state", failure.state.name());
      body.put("message", failure.getMessage());
      return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(body);
    }
  }
}
