package com.apiintel.developerstudio;

import com.apiintel.developerstudio.Models.Component;
import com.apiintel.developerstudio.Models.ConnectorMode;
import com.apiintel.developerstudio.Models.StepKey;
import com.apiintel.developerstudio.Models.StepState;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic tests: no Spring context, no I/O, no external calls.
 */
class DeveloperStudioLogicTest {

    // ---------------- Workflow state machine ----------------

    @Test
    void twelveStepsInOrderAndContractStepsSkippedWhenNoApiChange() {
        assertEquals(12, WorkflowStateMachine.ORDER.size());
        assertEquals(StepKey.JIRA_ANALYSIS, WorkflowStateMachine.ORDER.get(0));
        assertEquals(StepKey.SPLUNK_VERIFICATION, WorkflowStateMachine.ORDER.get(11));

        Map<StepKey, StepState> states = WorkflowStateMachine.initialStates(true);
        assertEquals(StepState.SKIPPED, states.get(StepKey.SWAGGER_CHANGE));
        assertEquals(StepState.SKIPPED, states.get(StepKey.POSTMAN_SYNC));
        assertEquals(StepState.PENDING, states.get(StepKey.CODING_AGENT));
        assertEquals(StepKey.JIRA_ANALYSIS,
                WorkflowStateMachine.nextPending(states).orElseThrow());
    }

    @Test
    void transitionsAreEnforcedAndTerminalStatesAreFinal() {
        assertTrue(WorkflowStateMachine.canTransition(StepState.PENDING, StepState.RUNNING));
        assertTrue(WorkflowStateMachine.canTransition(StepState.RUNNING, StepState.COMPLETED));
        assertTrue(WorkflowStateMachine.canTransition(
                StepState.WAITING_FOR_APPROVAL, StepState.RUNNING));
        assertTrue(WorkflowStateMachine.canTransition(StepState.FAILED, StepState.RUNNING));
        assertFalse(WorkflowStateMachine.canTransition(StepState.PENDING, StepState.COMPLETED));
        assertFalse(WorkflowStateMachine.canTransition(StepState.COMPLETED, StepState.RUNNING));
        assertFalse(WorkflowStateMachine.canTransition(StepState.SKIPPED, StepState.RUNNING));
        assertThrows(IllegalStateException.class, () -> WorkflowStateMachine.requireTransition(
                StepKey.GITHUB_PR, StepState.COMPLETED, StepState.RUNNING));
    }

    @Test
    void resumePointAndProgress() {
        Map<StepKey, StepState> states = WorkflowStateMachine.initialStates(false);
        states.put(StepKey.JIRA_ANALYSIS, StepState.COMPLETED);
        states.put(StepKey.COMPONENT_DISCOVERY, StepState.COMPLETED);
        states.put(StepKey.SWAGGER_CHANGE, StepState.FAILED);
        assertEquals(StepKey.SWAGGER_CHANGE,
                WorkflowStateMachine.resumePoint(states).orElseThrow());
        assertEquals(17, WorkflowStateMachine.progressPercent(states)); // 2 of 12

        states.put(StepKey.SWAGGER_CHANGE, StepState.BLOCKED);
        assertEquals(StepKey.SWAGGER_CHANGE,
                WorkflowStateMachine.resumePoint(states).orElseThrow());

        states.put(StepKey.SWAGGER_CHANGE, StepState.RUNNING);
        assertTrue(WorkflowStateMachine.resumePoint(states).isEmpty());
    }

    // ---------------- Approval engine ----------------

    @Test
    void fingerprintBindsEveryFieldAndInvalidatesOnChange() {
        String fingerprint = ApprovalEngine.fingerprint(
                "GITHUB_PR", "hash-a", "org/repo", "abc123", "release/1.2", "conn-1",
                StepKey.GITHUB_PR);
        assertEquals(64, fingerprint.length());
        assertTrue(ApprovalEngine.isValid(fingerprint, fingerprint));

        // Changing the commit (or artifact, repo, destination, connection, step)
        // must invalidate the approval.
        String changedCommit = ApprovalEngine.fingerprint(
                "GITHUB_PR", "hash-a", "org/repo", "def456", "release/1.2", "conn-1",
                StepKey.GITHUB_PR);
        assertFalse(ApprovalEngine.isValid(fingerprint, changedCommit));
        String changedArtifact = ApprovalEngine.fingerprint(
                "GITHUB_PR", "hash-b", "org/repo", "abc123", "release/1.2", "conn-1",
                StepKey.GITHUB_PR);
        assertFalse(ApprovalEngine.isValid(fingerprint, changedArtifact));
        assertFalse(ApprovalEngine.isValid(fingerprint, ""));
        assertFalse(ApprovalEngine.isValid(null, fingerprint));
    }

    @Test
    void approvalGatingReadsAutoWritesGatedNeverAutoMerge() {
        assertFalse(ApprovalEngine.requiresApproval("JIRA_ANALYSIS"));
        assertFalse(ApprovalEngine.requiresApproval("READ_COMPONENT"));
        assertFalse(ApprovalEngine.requiresApproval("COMPONENT_DISCOVERY"));
        assertTrue(ApprovalEngine.requiresApproval("SWAGGER_CHANGE"));
        assertTrue(ApprovalEngine.requiresApproval("CODING_AGENT_RUN"));
        assertTrue(ApprovalEngine.requiresApproval("GIT_PUSH"));
        assertTrue(ApprovalEngine.requiresApproval("CREATE_PULL_REQUEST"));
        assertTrue(ApprovalEngine.requiresApproval("DEPLOYMENT"));
        assertTrue(ApprovalEngine.requiresApproval("MERGE_PR"));
        assertTrue(ApprovalEngine.requiresApproval("AUTO_MERGE"));
        assertTrue(ApprovalEngine.requiresApproval("SOMETHING_UNKNOWN")); // fail closed
    }

    // ---------------- Component registry / branches ----------------

    @Test
    void branchResolutionExistingMissingAndFallbackSuggestion() {
        var existing = ComponentRegistry.resolveReleaseBranch(
                "release/{fixVersion}", "1.2.0", Set.of("main", "release/1.2.0"));
        assertTrue(existing.exists());
        assertEquals("release/1.2.0", existing.resolved());

        var missing = ComponentRegistry.resolveReleaseBranch(
                "release/{fixVersion}", "1.3.0", Set.of("main", "release/1.2.0"));
        assertFalse(missing.exists());
        assertEquals("release/1.3.0", missing.suggestion());

        var fallback = ComponentRegistry.resolveReleaseBranch(
                "release/{fixVersion}", "1.4.0", Set.of("main", "hotfix/release-1.4.0"));
        assertFalse(fallback.exists());
        assertEquals("hotfix/release-1.4.0", fallback.suggestion());

        assertThrows(IllegalArgumentException.class, () ->
                ComponentRegistry.resolveReleaseBranch("release/{fixVersion}", " ", Set.of()));
    }

    @Test
    void featureBranchPrTitleAndValidation() {
        assertEquals("feature/pay-123-add-refund-endpoint",
                ComponentRegistry.featureBranch("PAY-123", "Add refund endpoint!"));
        assertEquals("[PAY-123] Add refund endpoint",
                ComponentRegistry.prTitle("pay-123", "Add refund endpoint"));

        Component invalid = new Component(null, "", "not a url", "", "release/x",
                null, null, null, null, null, null, null, null, null, null);
        List<String> errors = ComponentRegistry.validate(invalid);
        assertTrue(errors.stream().anyMatch(e -> e.contains("name")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("repoUrl")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("{fixVersion}")));
    }

    // ---------------- Story intelligence ----------------

    @Test
    void storyClassificationCriteriaEndpointsAndQuestions() {
        String description = """
                Add a new API endpoint for refunds. Affects POST /v1/refunds and GET /v1/refunds/{id}.

                Acceptance criteria:
                - Given a paid order, when POST /v1/refunds is called, then a refund is created
                - Refund amount must not exceed the order total
                """;
        StoryIntelligence.Analysis analysis = StoryIntelligence.analyze(
                "Add refund endpoint", description, null, null, null);
        assertEquals(StoryIntelligence.Classification.API_CHANGE, analysis.classification());
        assertEquals(2, analysis.acceptanceCriteria().size());
        assertTrue(analysis.affectedEndpoints().contains("POST /v1/refunds"));
        assertTrue(analysis.affectedEndpoints().contains("GET /v1/refunds/{id}"));
        // Missing fix version and component must be asked about.
        assertTrue(analysis.missingInfoQuestions().stream()
                .anyMatch(q -> q.toLowerCase().contains("fix version")));
        assertTrue(analysis.missingInfoQuestions().stream()
                .anyMatch(q -> q.toLowerCase().contains("component")));

        assertEquals(StoryIntelligence.Classification.BUG_FIX,
                StoryIntelligence.classify("Fix null pointer in checkout", "error on submit"));
        assertEquals(StoryIntelligence.Classification.CONFIG,
                StoryIntelligence.classify("Update timeout property", "change config value"));
    }

    // ---------------- Contract diff ----------------

    @Test
    void contractDiffFlagsBreakingChanges() {
        String oldSpec = """
                openapi: 3.0.0
                paths:
                  /orders:
                    get:
                      responses:
                        '200': {description: ok}
                        '404': {description: missing}
                    post:
                      responses:
                        '201': {description: created}
                components:
                  schemas:
                    Order:
                      type: object
                      required: [id]
                      properties:
                        id: {type: string}
                        total: {type: number}
                        note: {type: string}
                """;
        String newSpec = """
                openapi: 3.0.0
                paths:
                  /orders:
                    get:
                      responses:
                        '200': {description: ok}
                  /refunds:
                    post:
                      responses:
                        '201': {description: created}
                components:
                  schemas:
                    Order:
                      type: object
                      required: [id, currency]
                      properties:
                        id: {type: string}
                        total: {type: string}
                        currency: {type: string}
                """;
        ContractDiff.DiffResult diff = ContractDiff.compare(oldSpec, newSpec);
        assertTrue(diff.breakingCount() >= 4, diff.summary());
        assertTrue(diff.changes().stream().anyMatch(c -> c.kind().equals("REMOVED_OPERATION")
                && c.breaking()));
        assertTrue(diff.changes().stream().anyMatch(c -> c.kind().equals("REMOVED_RESPONSE")
                && c.breaking()));
        assertTrue(diff.changes().stream().anyMatch(c -> c.kind().equals("REMOVED_PROPERTY")
                && c.breaking()));
        assertTrue(diff.changes().stream().anyMatch(
                c -> c.kind().equals("PROPERTY_TYPE_CHANGED") && c.breaking()));
        assertTrue(diff.changes().stream().anyMatch(
                c -> c.kind().equals("ADDED_REQUIRED_PROPERTY") && c.breaking()));
        assertTrue(diff.changes().stream().anyMatch(c -> c.kind().equals("ADDED_PATH")
                && !c.breaking()));
    }

    @Test
    void contractDiffAcceptsJsonAndIdenticalSpecsAreClean() {
        String json = "{\"openapi\":\"3.0.0\",\"paths\":{\"/a\":{\"get\":{\"responses\":"
                + "{\"200\":{\"description\":\"ok\"}}}}}}";
        ContractDiff.DiffResult diff = ContractDiff.compare(json, json);
        assertEquals(0, diff.breakingCount());
        assertTrue(diff.changes().isEmpty());
    }

    // ---------------- Postman merge ----------------

    @Test
    void postmanMergePreservesAuthVariablesAndExistingItems() {
        String existing = """
                {
                  "info": {"name": "Orders", "schema": "https://schema.getpostman.com/json/collection/v2.1.0/collection.json"},
                  "auth": {"type": "bearer", "bearer": [{"key": "token", "value": "{{token}}"}]},
                  "variable": [{"key": "baseUrl", "value": "https://example.test"}],
                  "event": [{"listen": "test", "script": {"exec": ["pm.test('ok', () => {})"]}}],
                  "item": [
                    {"name": "Get order", "request": {"method": "GET", "url": "{{baseUrl}}/orders/1"}},
                    {"name": "Legacy check", "request": {"method": "GET", "url": "{{baseUrl}}/legacy"}}
                  ]
                }
                """;
        String generated = """
                {
                  "info": {"name": "Generated"},
                  "item": [
                    {"name": "Get order", "request": {"method": "GET", "url": "{{baseUrl}}/orders/{id}"}},
                    {"name": "Create refund", "request": {"method": "POST", "url": "{{baseUrl}}/refunds"}}
                  ]
                }
                """;
        PostmanSync.MergeResult result = PostmanSync.merge(existing, generated);
        assertEquals(1, result.added());
        assertEquals(1, result.updated());
        assertEquals(1, result.preserved());
        assertTrue(result.collectionJson().contains("Legacy check"));      // never deleted
        assertTrue(result.collectionJson().contains("Create refund"));     // added
        assertTrue(result.collectionJson().contains("bearer"));            // auth preserved
        assertTrue(result.collectionJson().contains("baseUrl"));           // variables preserved
        assertTrue(result.collectionJson().contains("\"Orders\""));        // info preserved
    }

    // ---------------- BDD reuse ----------------

    @Test
    void bddReuseMatchesNormalisedStepsAndFindsDuplicates() {
        String feature = """
                Feature: Orders
                  Scenario: Happy path
                    Given a paid order "A-1" exists
                    When the customer requests a refund
                    Then the refund is created
                """;
        String stepDefs = """
                public class RefundSteps {
                    @Then("the refund status is {string}")
                    public void status(String s) {}
                }
                """;
        BddReuse.Plan plan = BddReuse.plan(List.of(
                "Given a paid order \"B-9\" exists",
                "When the customer requests a refund",
                "Then the refund status is \"APPROVED\"",
                "And an email is sent to the customer",
                "And an email is sent to the customer"), feature, stepDefs);
        assertEquals(3, plan.reusedCount());
        assertEquals(2, plan.newCount());
        assertEquals(1, plan.duplicates().size());
    }

    // ---------------- Splunk comparison ----------------

    @Test
    void splunkVerdicts() {
        var baseline = new SplunkComparison.Snapshot(0.5, 200, 10_000, Set.of("TimeoutError"));

        var healthy = SplunkComparison.compare(baseline,
                new SplunkComparison.Snapshot(0.6, 210, 10_200, Set.of("TimeoutError")));
        assertEquals(SplunkComparison.Verdict.HEALTHY, healthy.verdict());
        assertTrue(healthy.newSignatures().isEmpty());

        var degraded = SplunkComparison.compare(baseline,
                new SplunkComparison.Snapshot(1.4, 280, 9_800, Set.of("TimeoutError", "NpeError")));
        assertEquals(SplunkComparison.Verdict.DEGRADED, degraded.verdict());
        assertEquals(List.of("NpeError"), degraded.newSignatures());

        var critical = SplunkComparison.compare(baseline,
                new SplunkComparison.Snapshot(6.0, 500, 2_000,
                        Set.of("TimeoutError", "A", "B", "C")));
        assertEquals(SplunkComparison.Verdict.CRITICAL, critical.verdict());
        assertFalse(critical.reasons().isEmpty());
    }

    // ---------------- Prompt builder ----------------

    @Test
    void promptContainsDefinitionOfDoneAndNoSecretsGuardrail() {
        PromptBuilder.Context context = new PromptBuilder.Context(
                "PAY-123", "Add refund endpoint", "Allow refunds for paid orders.",
                List.of("Refund amount must not exceed the order total"),
                "payments", "https://github.com/example/payments",
                "feature/pay-123-add-refund-endpoint",
                "POST /v1/refunds added (non-breaking)", "Java 17, Spring Boot.");
        String prompt = PromptBuilder.buildCodingAgentPrompt(context);
        assertTrue(prompt.contains("Definition of done"));
        assertTrue(prompt.contains("No secrets"));
        assertTrue(prompt.contains("isolated worktree"));
        assertTrue(prompt.contains("JUnit"));
        assertTrue(prompt.contains("structured logging"));
        assertTrue(prompt.contains("never auto-merge") || prompt.contains("Never auto-merge"));
        assertTrue(prompt.contains("PAY-123"));

        String stylus = PromptBuilder.buildStylusContext(context);
        assertTrue(stylus.contains("planning context"));
        assertTrue(stylus.contains("No secrets"));
    }

    // ---------------- Connector catalog ----------------

    @Test
    void connectorCatalogIsHonestAboutConfiguration() {
        List<ConnectorCapabilities.Capability> catalog = ConnectorCapabilities.catalog();
        assertEquals(11, catalog.size());
        assertTrue(catalog.stream().noneMatch(ConnectorCapabilities.Capability::configured));
        assertTrue(catalog.stream().allMatch(c -> c.failureMessage().contains("not configured")));
        assertTrue(catalog.stream().allMatch(c -> c.failureMessage().contains("MFA")));
        assertEquals(ConnectorMode.NATIVE_API,
                ConnectorCapabilities.find("GitHub").orElseThrow().preferredMode());
        assertEquals(ConnectorMode.LOCAL_EXECUTION,
                ConnectorCapabilities.find("JUnit").orElseThrow().preferredMode());
    }

    // ---------------- Credential crypto (MongoDB encrypted fields) ----------------

    @Test
    void credentialCryptoRoundtripWithGeneratedKey() {
        String key = CredentialCrypto.generateKeyBase64();
        assertEquals(32, Base64.getDecoder().decode(key).length);
        CredentialCrypto crypto = new CredentialCrypto(key);
        assertTrue(crypto.isConfigured());

        String secret = "super-secret-token-value";
        CredentialCrypto.Encrypted encrypted = crypto.encrypt(secret);
        assertNotEquals(secret, encrypted.ciphertext());
        assertFalse(encrypted.ciphertext().contains(secret));
        assertFalse(encrypted.iv().isBlank());
        assertFalse(encrypted.salt().isBlank());
        assertEquals(CredentialCrypto.ALGORITHM, encrypted.algorithm());
        assertEquals(secret, crypto.decrypt(encrypted));
        assertEquals(secret, crypto.decrypt(
                encrypted.ciphertext(), encrypted.iv(), encrypted.salt()));

        // Fresh salt/IV per credential: same secret encrypts differently.
        CredentialCrypto.Encrypted again = crypto.encrypt(secret);
        assertNotEquals(encrypted.ciphertext(), again.ciphertext());
        assertNotEquals(encrypted.iv(), again.iv());
        assertNotEquals(encrypted.salt(), again.salt());
    }

    @Test
    void credentialCryptoFailsClosedWithoutValidKey() {
        for (String badKey : new String[]{null, "", "   ", "not-base64!!",
                Base64.getEncoder().encodeToString(new byte[16])}) {
            CredentialCrypto crypto = new CredentialCrypto(badKey);
            assertFalse(crypto.isConfigured());
            assertThrows(IllegalStateException.class, () -> crypto.encrypt("secret"));
            assertThrows(IllegalStateException.class,
                    () -> crypto.decrypt("AAAA", "AAAA", "AAAA"));
        }
    }

    @Test
    void credentialCryptoWrongKeyCannotDecrypt() {
        CredentialCrypto.Encrypted encrypted =
                new CredentialCrypto(CredentialCrypto.generateKeyBase64())
                        .encrypt("super-secret-token-value");
        CredentialCrypto other =
                new CredentialCrypto(CredentialCrypto.generateKeyBase64());
        assertThrows(IllegalStateException.class, () -> other.decrypt(encrypted));
    }
}
