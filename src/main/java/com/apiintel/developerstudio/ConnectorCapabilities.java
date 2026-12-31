package com.apiintel.developerstudio;

import com.apiintel.developerstudio.Models.ConnectorMode;

import java.util.List;
import java.util.Optional;

/**
 * Pure catalog of what each external system can do and how it would be
 * reached. This is descriptive only: nothing here performs a live call, and
 * every entry defaults to {@code configured=false} with an honest failure
 * message until a real connection is set up through the approved flow.
 *
 * <p>Hard rule for every mode: never bypass SSO or MFA, and never reuse
 * browser cookies or session tokens. Browser-assisted and manual-handoff
 * modes exist precisely so a human completes those steps themselves.</p>
 *
 * <p>When a connector credential is saved, it is stored only as AES-256-GCM
 * encrypted fields in the MongoDB {@code ds_connections} collection (see
 * {@link CredentialCrypto}); it is never returned by any API.</p>
 */
public final class ConnectorCapabilities {

    public record Capability(
            String name,
            ConnectorMode preferredMode,
            ConnectorMode fallbackMode,
            boolean configured,
            String setupGuidance,
            String failureMessage) {
    }

    private ConnectorCapabilities() {
    }

    public static List<Capability> catalog() {
        return List.of(
                capability("Jira", ConnectorMode.NATIVE_API, ConnectorMode.BROWSER_ASSISTED,
                        "Connect Jira through its REST API with an OAuth/API-token connection scoped to the project."),
                capability("GitHub", ConnectorMode.NATIVE_API, ConnectorMode.BROWSER_ASSISTED,
                        "Connect GitHub through the official API/MCP connection with repo-scoped permissions."),
                capability("Swagger (repo)", ConnectorMode.LOCAL_EXECUTION, ConnectorMode.MANUAL_HANDOFF,
                        "Point the component at the OpenAPI file path inside its repository; diffs run locally on file content."),
                capability("Postman", ConnectorMode.NATIVE_API, ConnectorMode.MANUAL_HANDOFF,
                        "Connect Postman with an API key, or export/import collection JSON manually for the merge tool."),
                capability("Stylus", ConnectorMode.SSO_DELEGATED, ConnectorMode.MANUAL_HANDOFF,
                        "Use the organisation SSO-delegated session, or paste the generated context package manually."),
                capability("Devin", ConnectorMode.NATIVE_API, ConnectorMode.MANUAL_HANDOFF,
                        "Connect Devin with its API key, or hand the generated coding prompt to a session manually."),
                capability("Copilot", ConnectorMode.SSO_DELEGATED, ConnectorMode.MANUAL_HANDOFF,
                        "Copilot runs under the developer's own SSO identity; hand it the generated prompt in the IDE."),
                capability("JUnit", ConnectorMode.LOCAL_EXECUTION, ConnectorMode.MANUAL_HANDOFF,
                        "Run the repository's own Maven/Gradle test task locally or in CI; paste results if run manually."),
                capability("BDD", ConnectorMode.LOCAL_EXECUTION, ConnectorMode.MANUAL_HANDOFF,
                        "Point at the BDD repository checkout; step-reuse planning runs locally on feature/step-def text."),
                capability("Jenkins/Azure", ConnectorMode.NATIVE_API, ConnectorMode.BROWSER_ASSISTED,
                        "Connect Jenkins/Azure DevOps with a scoped API token, or trigger the job in the browser yourself."),
                capability("Splunk", ConnectorMode.NATIVE_API, ConnectorMode.BROWSER_ASSISTED,
                        "Connect Splunk with a scoped search token, or run the comparison on exported baseline/current numbers."));
    }

    public static Optional<Capability> find(String name) {
        if (name == null) {
            return Optional.empty();
        }
        return catalog().stream()
                .filter(c -> c.name().equalsIgnoreCase(name.trim()))
                .findFirst();
    }

    private static Capability capability(String name, ConnectorMode preferred, ConnectorMode fallback,
                                         String setupGuidance) {
        return new Capability(name, preferred, fallback, false, setupGuidance,
                name + " is not configured, so no live call was made. " + setupGuidance
                        + " Never bypass SSO/MFA or reuse browser cookies to reach it.");
    }
}
