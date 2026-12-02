package com.apiintel.audit;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A user sees ONLY their own connection-audit rows (actor = principal). */
@RestController
@RequestMapping("/api/audit")
@PreAuthorize("isAuthenticated()")
public class AuditController {

  private final AuditService audit;

  public AuditController(AuditService audit) {
    this.audit = audit;
  }

  @GetMapping("/mine")
  public List<Map<String, Object>> mine(Principal principal) {
    return audit.listMine(principal.getName(), 100);
  }
}
