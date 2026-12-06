package com.apiintel.branchrun;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** REST boundary for repository-backed branch test runs. */
@RestController
@RequestMapping("/api/tests/branch-runs")
public class BranchRunController {
  private final BranchRunService service;

  public BranchRunController(BranchRunService service) {
    this.service = service;
  }

  @PostMapping
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object submit(@RequestBody ObjectNode body, Principal principal) {
    return service.submit(body, principal);
  }

  @GetMapping
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object list(Principal principal) {
    // The persisted log is excluded from list responses; fetch it through the paged endpoint.
    return service.list(principal).stream().map(run -> {
      var copy = run.deepCopy();
      copy.put("logSize", run.path("log").asText().length());
      copy.remove("log");
      return copy;
    }).toList();
  }

  @GetMapping("/{id}")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object get(@PathVariable String id, Principal principal) {
    var run = service.get(id, principal).deepCopy();
    run.put("logSize", service.get(id, principal).path("log").asText().length());
    run.remove("log");
    return run;
  }

  @PostMapping("/{id}/cancel")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object cancel(@PathVariable String id, Principal principal) {
    var run = service.cancel(id, principal).deepCopy();
    run.remove("log");
    return run;
  }

  @GetMapping("/{id}/log")
  @PreAuthorize("hasAnyRole('ADMIN','DEVELOPER','TESTER')")
  public Object log(
      @PathVariable String id,
      @RequestParam(defaultValue = "0") int offset,
      @RequestParam(defaultValue = "20000") int limit,
      Principal principal) {
    return service.log(id, offset, limit, principal);
  }
}
