package com.apiintel.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Session-expiry endpoints (§14, scenario C). Read-only listing plus
 * explicit resume actions — nothing here re-authenticates on the owner's
 * behalf or executes a run. Resume only re-queues; the scheduler's
 * execution-time revalidation decides whether the run actually runs.
 */
@RestController
@RequestMapping("/api/sessions")
public class SessionController {

  private final SessionManager sessions;

  public SessionController(SessionManager sessions) {
    this.sessions = sessions;
  }

  /** Runs paused for expired credentials, owned by the caller. */
  @GetMapping("/waiting")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public JsonNode waiting(Principal principal) {
    return sessions.waitingRunsNode(principal.getName());
  }

  /** Resume one paused run after re-authenticating the connection. */
  @PostMapping("/waiting/{runId}/resume")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public ObjectNode resume(@PathVariable String runId, Principal principal) {
    return sessions.resumeRun(runId, principal.getName());
  }

  /** Resume every waiting run the caller owns (ACTIVE schedules only). */
  @PostMapping("/waiting/resume-all")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public ObjectNode resumeAll(Principal principal) {
    return sessions.resumeAllWaiting(principal.getName());
  }
}
