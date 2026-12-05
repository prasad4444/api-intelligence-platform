package com.apiintel.studio;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** §12: UI-operation step validation — kinds, selectors, secrets, timeouts. */
class UiOperationTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static ObjectNode step(String kind) {
    return JSON.createObjectNode().put("kind", kind);
  }

  @Test
  void validStepsPass() {
    var steps = JSON.createArrayNode();
    steps.add(step("navigate").put("url", "https://app.example.com/chat"));
    steps.add(step("wait").put("selector", "role=button[name=\"Send\"]"));
    steps.add(step("enter").put("selector", "label=Message").put("value", "{{prompt}}"));
    steps.add(step("click").put("selector", "role=button[name=\"Send\"]"));
    steps.add(step("waitFor").put("selector", "[data-testid=answer]").put("expectedText", "done"));
    steps.add(step("extract").put("selector", "[data-testid=answer]").put("name", "answer"));
    assertTrue(UiOperation.validateSteps(steps).isEmpty());
    assertTrue(UiOperation.warnings(steps).isEmpty());
  }

  @Test
  void unknownKindIsRejected() {
    var steps = JSON.createArrayNode();
    steps.add(step("dance").put("selector", "#x"));
    assertFalse(UiOperation.validateSteps(steps).isEmpty());
  }

  @Test
  void arbitraryJavascriptIsRejected() {
    var steps = JSON.createArrayNode();
    steps.add(step("wait").put("script", "alert(1)"));
    var problems = UiOperation.validateSteps(steps);
    assertTrue(problems.stream().anyMatch(p -> p.contains("JavaScript")));
  }

  @Test
  void xpathSelectorsAreRejected() {
    var steps = JSON.createArrayNode();
    steps.add(step("click").put("selector", "xpath=//button[1]"));
    var problems = UiOperation.validateSteps(steps);
    assertTrue(problems.stream().anyMatch(p -> p.contains("XPath")));
  }

  @Test
  void brittleSelectorWarnsButDoesNotFailValidation() {
    var steps = JSON.createArrayNode();
    steps.add(step("click").put("selector", "div > div:nth-child(3) > button"));
    assertTrue(UiOperation.validateSteps(steps).isEmpty());
    assertFalse(UiOperation.warnings(steps).isEmpty());
    assertTrue(UiOperation.warnings(steps).get(0).contains("stable selector"));
  }

  @Test
  void stableSelectorsAreRecognised() {
    assertTrue(UiOperation.isStableSelector("role=button[name=\"Send\"]"));
    assertTrue(UiOperation.isStableSelector("label=Message"));
    assertTrue(UiOperation.isStableSelector("[data-testid=answer]"));
    assertTrue(UiOperation.isStableSelector("#submit"));
    assertFalse(UiOperation.isStableSelector("div > button"));
  }

  @Test
  void secretLookingEnterValueIsRejected() {
    var steps = JSON.createArrayNode();
    steps.add(step("enter").put("selector", "label=Token")
        .put("value", "sk-proj-abcdefghij1234567890"));
    var problems = UiOperation.validateSteps(steps);
    assertTrue(problems.stream().anyMatch(p -> p.contains("live secret")));
  }

  @Test
  void placeholderEnterValuePasses() {
    var steps = JSON.createArrayNode();
    steps.add(step("enter").put("selector", "label=Message").put("value", "{{prompt}}"));
    assertTrue(UiOperation.validateSteps(steps).isEmpty());
  }

  @Test
  void timeoutBoundsAreEnforced() {
    var steps = JSON.createArrayNode();
    steps.add(step("wait").put("timeoutMs", 5));
    assertFalse(UiOperation.validateSteps(steps).isEmpty());
    var ok = JSON.createArrayNode();
    ok.add(step("wait").put("timeoutMs", 5000));
    assertTrue(UiOperation.validateSteps(ok).isEmpty());
    assertEquals(5000, UiOperation.timeoutMs(ok.get(0)));
    assertEquals(UiOperation.DEFAULT_TIMEOUT_MS, UiOperation.timeoutMs(step("wait")));
  }

  @Test
  void stepLimitIsEnforced() {
    var steps = JSON.createArrayNode();
    for (int i = 0; i < UiOperation.MAX_STEPS + 1; i++) steps.add(step("wait"));
    assertFalse(UiOperation.validateSteps(steps).isEmpty());
  }

  @Test
  void mutatingKindsAreKnown() {
    assertTrue(UiOperation.isMutating("enter"));
    assertTrue(UiOperation.isMutating("click"));
    assertTrue(UiOperation.isMutating("download"));
    assertFalse(UiOperation.isMutating("navigate"));
    assertFalse(UiOperation.isMutating("extract"));
  }

  @Test
  void placeholderSubstitution() {
    assertEquals("hello world",
        UiOperation.substitute("hello {{name}}", Map.of("name", "world")));
    assertThrows(IllegalArgumentException.class,
        () -> UiOperation.substitute("hello {{missing}}", Map.of()));
  }
}
