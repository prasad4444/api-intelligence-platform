package com.apiintel.policy;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** GET /api/policy/modes payload: active modes plus the full mode catalog. */
class PolicyControllerTest {

  @Test
  void modesListsActiveAndAllWithEnforcementFlags() {
    var controller = new PolicyController(new PolicyService(new PolicyProperties("NO_EXTERNAL_AI,READ_ONLY")));
    Map<String, Object> body = controller.modes();
    assertEquals(java.util.List.of("NO_EXTERNAL_AI", "READ_ONLY"), body.get("modes"));
    @SuppressWarnings("unchecked")
    var all = (java.util.List<Map<String, Object>>) body.get("allModes");
    assertEquals(9, all.size());
    Map<String, Object> ai = all.stream().filter(m -> m.get("mode").equals("NO_EXTERNAL_AI")).findFirst().orElseThrow();
    assertEquals(true, ai.get("active"));
    assertEquals(true, ai.get("enforced"));
    assertFalse(((String) ai.get("description")).isBlank());
    Map<String, Object> localOnly = all.stream().filter(m -> m.get("mode").equals("LOCAL_ONLY")).findFirst().orElseThrow();
    assertEquals(false, localOnly.get("active"));
    assertEquals(false, localOnly.get("enforced"));
  }

  @Test
  void noModesActiveListsEmpty() {
    var controller = new PolicyController(PolicyService.permissive());
    assertEquals(java.util.List.of(), controller.modes().get("modes"));
  }
}
