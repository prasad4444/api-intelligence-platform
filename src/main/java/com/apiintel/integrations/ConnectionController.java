package com.apiintel.integrations;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/connections")
@PreAuthorize("isAuthenticated()")
public class ConnectionController {

  private final ConnectionService connections;
  private final ConnectionHealthService health;

  @Autowired
  public ConnectionController(ConnectionService connections, ConnectionHealthService health) {
    this.connections = connections;
    this.health = health;
  }

  /** Tests that wire the controller by hand keep working without a health bean. */
  public ConnectionController(ConnectionService connections) {
    this(connections, new ConnectionHealthService(connections));
  }

  @GetMapping
  public List<ObjectNode> mine(Principal principal) {
    return connections.listMine(principal.getName());
  }

  /** Read-only health summary for the Connection Health dashboard. */
  @GetMapping("/health")
  public ObjectNode health(Principal principal) {
    return health.health(principal.getName());
  }

  @GetMapping("/definitions")
  public List<ObjectNode> definitions() {
    return connections.listDefinitions();
  }

  @PostMapping
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public ObjectNode connect(@RequestBody ObjectNode body, Principal principal) {
    return connections.connect(body, principal.getName());
  }

  @PostMapping("/{id}/test")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public ObjectNode test(
    @PathVariable String id,
    @RequestBody(required = false) ObjectNode body,
    Principal principal
  ) {
    boolean synthetic = body != null && body.path("confirmSyntheticPrompt").asBoolean(false);
    return connections.verify(id, principal.getName(), synthetic);
  }

  @PostMapping("/{id}/reconnect")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public ObjectNode reconnect(@PathVariable String id, @RequestBody ObjectNode body, Principal principal) {
    return connections.reconnect(id, body, principal.getName());
  }

  @DeleteMapping("/{id}")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public ObjectNode disconnect(@PathVariable String id, Principal principal) {
    return connections.disconnect(id, principal.getName());
  }

  @PostMapping("/{id}/delete")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public ObjectNode delete(@PathVariable String id, Principal principal) {
    return connections.deleteConnection(id, principal.getName());
  }

  @PostMapping("/dedupe")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public ObjectNode dedupe(Principal principal) {
    return connections.dedupeMine(principal.getName());
  }

  @GetMapping("/{id}")
  public ObjectNode get(@PathVariable String id, Principal principal) {
    return connections.redact(connections.getOwned(id, principal.getName()));
  }

  @GetMapping("/providers")
  public Map<String, Object> providers() {
    return Map.of("providers", ConnectionService.PROVIDERS, "states", ConnectionService.STATES);
  }
}
