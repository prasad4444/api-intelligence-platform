package com.apiintel.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Per-user Utilities Browser tab persistence. */
@RestController
@RequestMapping("/api/studio/browser-tabs")
public class BrowserTabController {
  private final BrowserTabService service;

  public BrowserTabController(BrowserTabService service) {
    this.service = service;
  }

  @PutMapping
  @PreAuthorize("isAuthenticated()")
  public Object save(@RequestBody ObjectNode body, Principal principal) {
    return service.save(body, principal);
  }

  @GetMapping
  @PreAuthorize("isAuthenticated()")
  public Object restore(Principal principal) {
    return service.restore(principal);
  }

  @DeleteMapping
  @PreAuthorize("isAuthenticated()")
  public Object delete(Principal principal) {
    service.delete(principal);
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var out = mapper.createObjectNode();
    out.put("deleted", true);
    return out;
  }
}
