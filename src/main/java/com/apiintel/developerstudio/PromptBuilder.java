package com.apiintel.developerstudio;

import java.util.List;

/**
 * Pure prompt/context construction for the planning assistant (Stylus) and
 * the coding agent. Prompts are assembled only from the supplied story,
 * component, contract summary, and standards — they never contain secrets,
 * and they always carry the same guardrails and definition of done.
 */
public final class PromptBuilder {

    public record Context(
            String storyKey,
            String title,
            String description,
            List<String> acceptanceCriteria,
            String componentName,
            String repoUrl,
            String featureBranch,
            String contractSummary,
            String standards) {
        public Context {
            acceptanceCriteria = acceptanceCriteria == null ? List.of() : List.copyOf(acceptanceCriteria);
        }
    }

    private PromptBuilder() {
    }

    /** Context package handed to the planning assistant before coding starts. */
    public static String buildStylusContext(Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Developer Studio — planning context\n\n");
        appendStory(sb, context);
        appendComponent(sb, context);
        if (!isBlank(context.contractSummary())) {
            sb.append("\n## Contract summary\n").append(context.contractSummary().trim()).append('\n');
        }
        if (!isBlank(context.standards())) {
            sb.append("\n## Engineering standards\n").append(context.standards().trim()).append('\n');
        }
        sb.append("""

                ## What is needed from planning
                - A step-by-step implementation plan mapped to the acceptance criteria.
                - Files/modules likely to change, and any contract (Swagger/OpenAPI) impact.
                - Risks, unknowns, and questions that must be answered before coding.
                - Test strategy: repo-native JUnit tests plus BDD scenarios to add or reuse.
                """);
        appendGuardrails(sb);
        return sb.toString();
    }

    /** Prompt handed to the coding agent for the implementation step. */
    public static String buildCodingAgentPrompt(Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Developer Studio — coding task\n\n");
        appendStory(sb, context);
        appendComponent(sb, context);
        if (!isBlank(context.contractSummary())) {
            sb.append("\n## Contract summary\n").append(context.contractSummary().trim()).append('\n');
            sb.append("Implement exactly this contract; do not widen or change it without approval.\n");
        }
        if (!isBlank(context.standards())) {
            sb.append("\n## Engineering standards\n").append(context.standards().trim()).append('\n');
        }
        sb.append("""

                ## Instructions
                - Work only in an isolated worktree/branch for this story; never commit to the
                  default or release branch.
                - Make the smallest change that satisfies the acceptance criteria.
                - Add or update repo-native JUnit tests covering the new behaviour and edge cases,
                  and run the module's test suite before finishing.
                - Use structured logging (key=value or JSON fields, correlation id where the codebase
                  supports it); never log secrets, tokens, passwords, or personal data.
                - Follow the existing code style and patterns of the repository.
                - Do not push, open a pull request, deploy, or merge: those steps are separately
                  approved. Never auto-merge under any circumstances.
                - If information is missing or the contract is ambiguous, stop and report the
                  question instead of guessing.
                """);
        appendGuardrails(sb);
        appendDefinitionOfDone(sb);
        return sb.toString();
    }

    private static void appendStory(StringBuilder sb, Context context) {
        sb.append("## Story\n");
        if (!isBlank(context.storyKey())) {
            sb.append("- Key: ").append(context.storyKey().trim()).append('\n');
        }
        if (!isBlank(context.title())) {
            sb.append("- Title: ").append(context.title().trim()).append('\n');
        }
        if (!isBlank(context.description())) {
            sb.append("\n").append(context.description().trim()).append('\n');
        }
        if (!context.acceptanceCriteria().isEmpty()) {
            sb.append("\n### Acceptance criteria\n");
            for (String criterion : context.acceptanceCriteria()) {
                sb.append("- ").append(criterion.trim()).append('\n');
            }
        }
    }

    private static void appendComponent(StringBuilder sb, Context context) {
        if (isBlank(context.componentName()) && isBlank(context.repoUrl())
                && isBlank(context.featureBranch())) {
            return;
        }
        sb.append("\n## Component\n");
        if (!isBlank(context.componentName())) {
            sb.append("- Name: ").append(context.componentName().trim()).append('\n');
        }
        if (!isBlank(context.repoUrl())) {
            sb.append("- Repository: ").append(context.repoUrl().trim()).append('\n');
        }
        if (!isBlank(context.featureBranch())) {
            sb.append("- Feature branch: ").append(context.featureBranch().trim()).append('\n');
        }
    }

    private static void appendGuardrails(StringBuilder sb) {
        sb.append("""

                ## Guardrails
                - No secrets: never request, embed, print, or commit credentials, tokens, API keys,
                  passwords, cookies, or session data. If a step needs a credential, stop and ask
                  for it to be configured through the approved connection flow.
                - Never bypass SSO, MFA, or access controls, and never reuse browser cookies.
                - Work in an isolated worktree; leave other branches and checkouts untouched.
                - Report honestly what was verified and what was not; never claim a test, build,
                  deployment, or integration succeeded without evidence.
                """);
    }

    private static void appendDefinitionOfDone(StringBuilder sb) {
        sb.append("""

                ## Definition of done
                - [ ] Every acceptance criterion is implemented and demonstrably met.
                - [ ] Repo-native JUnit tests added/updated and the module test suite passes.
                - [ ] Contract (Swagger/OpenAPI) and Postman collection updated if the API changed.
                - [ ] Structured logging added for new paths; no secrets or personal data logged.
                - [ ] Change is confined to the isolated feature branch/worktree.
                - [ ] Summary of changes, files touched, and test evidence provided for review.
                - [ ] Push, pull request, deployment, and merge left for separate human approval
                      (never auto-merge).
                """);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
