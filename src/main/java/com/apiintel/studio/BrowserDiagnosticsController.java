package com.apiintel.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Browser compatibility diagnostics (§10).
 *
 * <p>{@code GET /api/studio/browser/diagnostics} is a static check — it
 * never launches a browser. {@code POST /api/studio/browser/diagnose}
 * classifies a launch-failure message the caller supplies (for example
 * the error text of a failed studio launch) into a diagnostic code with
 * an actionable remediation.
 */
@RestController
@RequestMapping("/api/studio/browser")
@PreAuthorize("isAuthenticated()")
public class BrowserDiagnosticsController {

  private final BrowserDiagnosticsService diagnostics;

  public BrowserDiagnosticsController(BrowserDiagnosticsService diagnostics) {
    this.diagnostics = diagnostics;
  }

  @GetMapping("/diagnostics")
  public ObjectNode diagnostics(Principal principal) {
    return diagnostics.diagnostics();
  }

  @PostMapping("/diagnose")
  public ObjectNode diagnose(@RequestBody ObjectNode body, Principal principal) {
    return diagnostics.diagnose(body.path("error").asText(""));
  }
}
