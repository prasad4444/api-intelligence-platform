package com.apiintel.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Browser UI operations (§12): declarative steps for connectors, their
 * runs (including dry runs), cancellation and execution history.
 */
@RestController
@RequestMapping("/api/studio/ui-operations")
@PreAuthorize("isAuthenticated()")
public class UiOperationController {

  private final UiOperationService operations;

  public UiOperationController(UiOperationService operations) {
    this.operations = operations;
  }

  @PostMapping
  public ObjectNode save(@RequestBody ObjectNode body, Principal principal) {
    return operations.saveOperation(body.path("connectionId").asText(), body, principal.getName());
  }

  @GetMapping
  public List<ObjectNode> list(@RequestParam String connectionId, Principal principal) {
    return operations.listOperations(connectionId, principal.getName());
  }

  @GetMapping("/{id}")
  public ObjectNode get(@PathVariable String id, Principal principal) {
    return operations.getOperation(id, principal.getName());
  }

  @PostMapping("/{id}/run")
  public ObjectNode run(@PathVariable String id, @RequestBody(required = false) ObjectNode body,
      Principal principal) {
    ObjectNode input = body == null
        ? com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode() : body;
    return operations.runOperation(id, input, principal.getName());
  }

  @GetMapping("/{id}/runs")
  public List<ObjectNode> runs(@PathVariable String id, Principal principal) {
    return operations.runsForOperation(id, principal.getName());
  }

  @GetMapping("/runs/{runId}")
  public ObjectNode runDetail(@PathVariable String runId, Principal principal) {
    return operations.getRun(runId, principal.getName());
  }

  @PostMapping("/runs/{runId}/cancel")
  public ObjectNode cancelRun(@PathVariable String runId, Principal principal) {
    return operations.cancelRun(runId, principal.getName());
  }
}
