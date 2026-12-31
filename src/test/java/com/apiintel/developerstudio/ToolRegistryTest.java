package com.apiintel.developerstudio;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic tests for the individual-tool catalog: no Spring, no MongoDB.
 */
class ToolRegistryTest {

    @Test
    void elevenToolsInGroupOrder() {
        List<ToolRegistry.Tool> catalog = ToolRegistry.catalog();
        assertEquals(11, catalog.size());
        assertEquals(
                List.of("jira", "swagger", "postman", "stylus", "coding-agent",
                        "github", "junit", "bdd", "deployment", "splunk", "connections"),
                catalog.stream().map(ToolRegistry.Tool::id).toList());
        assertEquals(List.of("Plan", "Build", "Verify", "Operate", "System"),
                ToolRegistry.groups());
        // Tools appear grouped in the declared group order.
        List<String> groupsInCatalogOrder = catalog.stream()
                .map(ToolRegistry.Tool::group)
                .distinct()
                .toList();
        assertEquals(ToolRegistry.groups(), groupsInCatalogOrder);
        assertEquals(Set.of("jira"),
                idsInGroup(catalog, "Plan"));
        assertEquals(Set.of("swagger", "postman", "stylus", "coding-agent", "github"),
                idsInGroup(catalog, "Build"));
        assertEquals(Set.of("junit", "bdd"), idsInGroup(catalog, "Verify"));
        assertEquals(Set.of("deployment", "splunk"), idsInGroup(catalog, "Operate"));
        assertEquals(Set.of("connections"), idsInGroup(catalog, "System"));
    }

    @Test
    void everyToolIsStandaloneAndFullyDescribed() {
        for (ToolRegistry.Tool tool : ToolRegistry.catalog()) {
            assertTrue(tool.standalone(), tool.id() + " must be usable standalone");
            assertFalse(tool.label().isBlank(), tool.id());
            assertFalse(tool.purpose().isBlank(), tool.id());
            assertFalse(tool.inputs().isEmpty(), tool.id());
            assertFalse(tool.outputs().isEmpty(), tool.id());
            assertFalse(tool.approvalRequirement().isBlank(), tool.id());
            assertFalse(tool.connectorName().isBlank(), tool.id());
        }
        // Ids are unique.
        assertEquals(11, ToolRegistry.catalog().stream()
                .map(ToolRegistry.Tool::id).collect(Collectors.toSet()).size());
    }

    @Test
    void findIsCaseInsensitiveAndUnknownIsEmpty() {
        assertEquals("swagger", ToolRegistry.find("swagger").orElseThrow().id());
        assertEquals("swagger", ToolRegistry.find("SWAGGER").orElseThrow().id());
        assertEquals("coding-agent", ToolRegistry.find(" Coding-Agent ").orElseThrow().id());
        assertTrue(ToolRegistry.find("no-such-tool").isEmpty());
        assertTrue(ToolRegistry.find("").isEmpty());
        assertTrue(ToolRegistry.find(null).isEmpty());
    }

    @Test
    void gatedToolsStateTheirApprovalRequirement() {
        for (String id : List.of("coding-agent", "github", "deployment")) {
            ToolRegistry.Tool tool = ToolRegistry.find(id).orElseThrow();
            assertNotNull(tool.approvalRequirement(), id);
            assertFalse(tool.approvalRequirement().isBlank(), id);
            assertTrue(tool.approvalRequirement().toLowerCase().contains("approval"),
                    id + ": " + tool.approvalRequirement());
        }
        assertTrue(ToolRegistry.find("github").orElseThrow().approvalRequirement()
                .toLowerCase().contains("never automatic"));
    }

    @Test
    void stepKeysLinkToolsToUnifiedPipelineExceptConnections() {
        assertEquals("JIRA_ANALYSIS", ToolRegistry.find("jira").orElseThrow().stepKey());
        assertEquals("SWAGGER_CHANGE", ToolRegistry.find("swagger").orElseThrow().stepKey());
        assertEquals("POSTMAN_SYNC", ToolRegistry.find("postman").orElseThrow().stepKey());
        assertEquals("STYLUS_PLAN", ToolRegistry.find("stylus").orElseThrow().stepKey());
        assertEquals("CODING_AGENT", ToolRegistry.find("coding-agent").orElseThrow().stepKey());
        assertEquals("GITHUB_PR", ToolRegistry.find("github").orElseThrow().stepKey());
        assertEquals("JUNIT_VALIDATION", ToolRegistry.find("junit").orElseThrow().stepKey());
        assertEquals("BDD_REPO", ToolRegistry.find("bdd").orElseThrow().stepKey());
        assertEquals("DEPLOYMENT", ToolRegistry.find("deployment").orElseThrow().stepKey());
        assertEquals("SPLUNK_VERIFICATION",
                ToolRegistry.find("splunk").orElseThrow().stepKey());
        assertNull(ToolRegistry.find("connections").orElseThrow().stepKey());
        // Every non-null step key is a real pipeline step.
        for (ToolRegistry.Tool tool : ToolRegistry.catalog()) {
            if (tool.stepKey() != null) {
                assertNotNull(Models.StepKey.valueOf(tool.stepKey()), tool.id());
            }
        }
    }

    private static Set<String> idsInGroup(List<ToolRegistry.Tool> catalog, String group) {
        return catalog.stream()
                .filter(tool -> tool.group().equals(group))
                .map(ToolRegistry.Tool::id)
                .collect(Collectors.toSet());
    }
}
