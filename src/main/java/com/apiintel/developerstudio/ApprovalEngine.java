package com.apiintel.developerstudio;

import com.apiintel.developerstudio.Models.StepKey;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Pure approval rules.
 *
 * <p>An approval is bound to a SHA-256 fingerprint of everything that defines
 * the action being approved: the action itself, the artifact hash, the repo,
 * the commit, the destination, the connection, and the pipeline step. If any
 * of those change after approval, the fingerprint changes and the approval is
 * no longer valid — it must be requested again. This prevents approving one
 * diff/commit and executing another.</p>
 */
public final class ApprovalEngine {

    private ApprovalEngine() {
    }

    public static String fingerprint(String action, String artifactHash, String repo,
                                     String commitSha, String destination, String connectionId,
                                     StepKey step) {
        String material = String.join("\n",
                nullToEmpty(action).trim().toUpperCase(Locale.ROOT),
                nullToEmpty(artifactHash).trim(),
                nullToEmpty(repo).trim(),
                nullToEmpty(commitSha).trim(),
                nullToEmpty(destination).trim(),
                nullToEmpty(connectionId).trim(),
                step == null ? "" : step.name());
        return sha256Hex(material);
    }

    public static String sha256Hex(String material) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(nullToEmpty(material).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is guaranteed by the JCA specification.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * True only when both fingerprints are present and identical. Compared in
     * constant time; a blank fingerprint is never valid.
     */
    public static boolean isValid(String approvalFingerprint, String currentFingerprint) {
        if (approvalFingerprint == null || approvalFingerprint.isBlank()
                || currentFingerprint == null || currentFingerprint.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                approvalFingerprint.trim().getBytes(StandardCharsets.UTF_8),
                currentFingerprint.trim().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Whether an action needs a human approval before it runs.
     *
     * <ul>
     *   <li>Reads and analysis run automatically.</li>
     *   <li>Swagger/contract changes, coding-agent runs, pushes, pull
     *       requests, commits, Postman sync, BDD repo writes, and deployments
     *       are gated.</li>
     *   <li>Merging is never automatic — it always requires approval, and
     *       Developer Studio itself never performs a merge.</li>
     *   <li>Unknown actions fail closed (approval required).</li>
     * </ul>
     */
    public static boolean requiresApproval(String action) {
        if (action == null || action.isBlank()) {
            return true;
        }
        String a = action.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');

        // Never auto-merge, whatever else the name contains.
        if (a.contains("MERGE")) {
            return true;
        }
        // Gated writes / executions.
        if (a.contains("SWAGGER") || a.contains("OPENAPI") || a.contains("CONTRACT_CHANGE")
                || a.contains("CODING_AGENT") || a.contains("AGENT_RUN") || a.contains("DEVIN")
                || a.contains("COPILOT") || a.contains("PUSH") || a.contains("PULL_REQUEST")
                || a.equals("PR") || a.startsWith("PR_") || a.endsWith("_PR") || a.contains("_PR_")
                || a.contains("DEPLOY") || a.contains("COMMIT") || a.contains("POSTMAN_SYNC")
                || a.contains("BDD_REPO") || a.contains("BDD_WRITE") || a.contains("RELEASE")) {
            return true;
        }
        // Reads / analysis are automatic.
        if (a.startsWith("READ") || a.startsWith("GET") || a.startsWith("LIST")
                || a.startsWith("SEARCH") || a.startsWith("ANALY") || a.contains("ANALYSIS")
                || a.contains("DISCOVERY") || a.contains("CLASSIFY") || a.contains("COMPARE")
                || a.contains("DIFF") || a.contains("PLAN") || a.contains("VERIFY_READ")
                || a.contains("SPLUNK_QUERY") || a.contains("JUNIT") || a.contains("TEST_RUN")
                || a.contains("BDD_RUN")) {
            return false;
        }
        // Fail closed for anything unrecognised.
        return true;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
