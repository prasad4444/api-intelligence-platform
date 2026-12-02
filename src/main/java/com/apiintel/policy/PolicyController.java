package com.apiintel.policy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Policy visibility (§55): which modes are active in this deployment and
 * which modes exist at all. Read-only; modes themselves are startup
 * configuration ({@code platform.policy.modes}), not something the API can
 * change at runtime — a mode that could be switched off by an API call
 * would not be a policy.
 */
@RestController
@RequestMapping("/api/policy")
@PreAuthorize("isAuthenticated()")
public class PolicyController {

  private final PolicyService policies;

  public PolicyController(PolicyService policies) {
    this.policies = policies;
  }

  @GetMapping("/modes")
  public Map<String, Object> modes() {
    var active = policies.activeModes();
    List<Map<String, Object>> all = new ArrayList<>();
    for (PolicyMode mode : PolicyMode.values()) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("mode", mode.name());
      entry.put("description", mode.description());
      entry.put("active", active.contains(mode));
      entry.put("enforced", mode.enforcedInPhase1());
      all.add(entry);
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("modes", active.stream().map(PolicyMode::name).toList());
    body.put("allModes", all);
    return body;
  }
}
