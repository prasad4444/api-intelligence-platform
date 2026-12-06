package com.apiintel.diagnostics;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Corporate network &amp; certificate diagnostics (§16, F-16-01).
 * Read-only: the endpoint observes the machine's network state and
 * reports it. It performs no mutation, downloads nothing, and returns no
 * secret material (proxy values are never included).
 */
@RestController
@RequestMapping("/api/diagnostics")
@PreAuthorize("isAuthenticated()")
public class NetworkDiagnosticsController {

  private final NetworkDiagnosticsService diagnostics;
  private final com.apiintel.store.StorageMode storage;

  public NetworkDiagnosticsController(NetworkDiagnosticsService diagnostics,
      com.apiintel.store.StorageMode storage) {
    this.diagnostics = diagnostics;
    this.storage = storage;
  }

  /** Active persistence backend without connection details (§F-storage). */
  @GetMapping("/storage")
  public ObjectNode storage() {
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var out = mapper.createObjectNode();
    out.put("backend", storage.mode());
    out.put("restartRequiredToSwitch", true);
    return out;
  }

  @GetMapping("/network")
  public ObjectNode network() {
    return diagnostics.report();
  }
}
