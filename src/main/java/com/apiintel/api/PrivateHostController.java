package com.apiintel.api;

import com.apiintel.integrations.ApprovedHosts;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Admin-only private-host approvals (ADR-01, F-SEC-01).
 *
 * <p>Approving a private host is a separate, explicit, audited action — it
 * is never a side effect of connecting or saving a connector. An approval
 * persists one row per host in the {@code private-host-approvals} record
 * kind and writes a row to the V7 {@code connection_audit} table
 * (action {@code private-host:approve} / {@code private-host:revoke},
 * provider {@code private-host}, subject = the host). A reason is required
 * on approval so the audit trail says why the host was trusted.
 */
@RestController
@RequestMapping("/api/admin/private-hosts")
@PreAuthorize("hasRole('ADMIN')")
public class PrivateHostController {

  private final ApprovedHosts approved;

  public PrivateHostController(ApprovedHosts approved) {
    this.approved = approved;
  }

  /** Persisted private-host approvals, newest first. */
  @GetMapping
  public List<ObjectNode> list() {
    return approved.listPrivateHosts();
  }

  /**
   * Approve a private host. Body: {@code {"host": "db.internal.example",
   * "reason": "Internal Postgres behind the VPN"}}. The host may be a bare
   * hostname / IP literal or a full URL (only its host is used); no port,
   * path or credentials are accepted.
   */
  @PostMapping
  public ObjectNode approve(@RequestBody ObjectNode body, Principal principal) {
    return approved.approvePrivateHost(
      body.path("host").asText(""),
      principal.getName(),
      body.path("reason").asText("")
    );
  }

  /** Revoke a private-host approval. The host is a query parameter so dotted names need no encoding tricks. */
  @DeleteMapping
  public ObjectNode revoke(
      @RequestParam("host") String host,
      @RequestParam(value = "reason", required = false, defaultValue = "") String reason,
      Principal principal) {
    return approved.revokePrivateHost(host, principal.getName(), reason);
  }
}
