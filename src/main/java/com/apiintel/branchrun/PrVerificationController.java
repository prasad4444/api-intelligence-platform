package com.apiintel.branchrun;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Pull-request verification preview and stale-result checks. */
@RestController
@RequestMapping("/api/tests/pr-verification")
public class PrVerificationController {
  private final PrVerificationService service;

  public PrVerificationController(PrVerificationService service) {
    this.service = service;
  }

  @PostMapping("/preview")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object preview(@RequestBody ObjectNode body, Principal principal) {
    try {
      return service.preview(body.path("connectionId").asText(), body.path("repository").asText(),
          body.path("pullNumber").asInt(), principal);
    } catch (com.apiintel.integrations.GitHubDiscoveryService.DiscoveryFailure failure) {
      var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
      var error = mapper.createObjectNode();
      error.put("state", failure.state.name());
      error.put("message", failure.getMessage());
      return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(error);
    }
  }

  @PostMapping("/stale")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object stale(@RequestBody ObjectNode body, Principal principal) {
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var out = mapper.createObjectNode();
    out.put("stale", service.stale(body.path("connectionId").asText(), body.path("repository").asText(),
        body.path("pullNumber").asInt(), body.path("headSha").asText(), principal));
    return out;
  }
}
