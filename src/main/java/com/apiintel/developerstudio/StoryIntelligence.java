package com.apiintel.developerstudio;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure, heuristic story analysis. Everything here is a best-effort reading of
 * the story text — it never invents endpoints, criteria, or facts that are not
 * in the text, and missing information is surfaced as questions.
 */
public final class StoryIntelligence {

    public enum Classification {
        API_CHANGE, BUG_FIX, ENHANCEMENT, CONFIG, OTHER
    }

    public record Analysis(
            Classification classification,
            List<String> acceptanceCriteria,
            List<String> missingInfoQuestions,
            List<String> affectedEndpoints) {
    }

    private static final Pattern ENDPOINT =
            Pattern.compile("\\b(GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)\\s+(/[^\\s,;\\)\\]\"'`]+)");
    private static final Pattern BULLET = Pattern.compile("^\\s*(?:[-*•]|\\d+[.)])\\s+(.*\\S)\\s*$");

    private StoryIntelligence() {
    }

    public static Analysis analyze(String title, String description, String acceptanceCriteriaText,
                                   String fixVersion, String componentId) {
        String combined = join(title, description, acceptanceCriteriaText);
        List<String> criteria = extractAcceptanceCriteria(
                isBlank(acceptanceCriteriaText) ? combined : acceptanceCriteriaText);
        return new Analysis(
                classify(title, description),
                criteria,
                missingInfoQuestions(title, description, criteria, fixVersion, componentId),
                affectedEndpoints(combined));
    }

    public static Classification classify(String title, String description) {
        String text = join(title, description).toLowerCase(Locale.ROOT);
        boolean mentionsApi = containsAny(text, "api", "endpoint", "swagger", "openapi",
                "contract", "request body", "response body", "rest ");
        boolean changesApi = containsAny(text, "add", "new", "change", "modify", "remove",
                "deprecat", "expose", "introduce");
        if (mentionsApi && changesApi) {
            return Classification.API_CHANGE;
        }
        if (containsAny(text, "config", "property", "feature flag", "toggle", "environment variable",
                "timeout value", "threshold")) {
            return Classification.CONFIG;
        }
        if (containsAny(text, "bug", "defect", "fix", "error", "exception", "fails", "failing",
                "broken", "regression", "incorrect", "null pointer", "500 ")) {
            return Classification.BUG_FIX;
        }
        if (containsAny(text, "enhance", "improve", "add", "new feature", "support", "allow",
                "enable", "extend")) {
            return Classification.ENHANCEMENT;
        }
        return Classification.OTHER;
    }

    /**
     * Acceptance criteria from story text: bullet/numbered lines under an
     * "acceptance criteria" heading when present, otherwise any
     * Given/When/Then lines, otherwise all bullet lines.
     */
    public static List<String> extractAcceptanceCriteria(String text) {
        if (isBlank(text)) {
            return List.of();
        }
        String[] lines = text.split("\\R");
        List<String> underHeading = new ArrayList<>();
        List<String> givenWhenThen = new ArrayList<>();
        List<String> allBullets = new ArrayList<>();
        boolean inCriteriaSection = false;
        boolean sawHeading = false;

        for (String line : lines) {
            String trimmed = line.trim();
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (lower.startsWith("acceptance criteria") || lower.equals("ac:") || lower.startsWith("ac -")) {
                inCriteriaSection = true;
                sawHeading = true;
                continue;
            }
            if (inCriteriaSection && isHeadingLine(trimmed)) {
                inCriteriaSection = false;
            }
            Matcher bullet = BULLET.matcher(line);
            String content = bullet.matches() ? bullet.group(1).trim() : trimmed;
            if (content.isEmpty()) {
                continue;
            }
            if (bullet.matches()) {
                allBullets.add(content);
                if (inCriteriaSection) {
                    underHeading.add(content);
                }
            } else if (inCriteriaSection && !isHeadingLine(trimmed)) {
                underHeading.add(content);
            }
            String c = content.toLowerCase(Locale.ROOT);
            if (c.startsWith("given ") || c.startsWith("when ") || c.startsWith("then ")) {
                givenWhenThen.add(content);
            }
        }
        List<String> chosen = sawHeading && !underHeading.isEmpty() ? underHeading
                : !givenWhenThen.isEmpty() ? givenWhenThen : allBullets;
        return List.copyOf(new LinkedHashSet<>(chosen));
    }

    /** Questions for information the pipeline needs but the story lacks. */
    public static List<String> missingInfoQuestions(String title, String description,
                                                    List<String> acceptanceCriteria,
                                                    String fixVersion, String componentId) {
        List<String> questions = new ArrayList<>();
        if (isBlank(title)) {
            questions.add("What is the story title?");
        }
        if (isBlank(description) || description.trim().length() < 40) {
            questions.add("Can you expand the description: what should change, for whom, and why?");
        }
        if (acceptanceCriteria == null || acceptanceCriteria.isEmpty()) {
            questions.add("What are the acceptance criteria (ideally Given/When/Then)?");
        }
        if (isBlank(fixVersion)) {
            questions.add("Which fix version / release does this target? Needed to resolve the release branch.");
        }
        if (isBlank(componentId)) {
            questions.add("Which component/service owns this change?");
        }
        Classification classification = classify(title, description);
        if (classification == Classification.API_CHANGE
                && affectedEndpoints(join(title, description)).isEmpty()) {
            questions.add("Which endpoints (METHOD /path) does this API change affect?");
        }
        if (classification == Classification.BUG_FIX
                && !containsAny(join(title, description).toLowerCase(Locale.ROOT),
                "steps to reproduce", "reproduce", "expected", "actual")) {
            questions.add("What are the steps to reproduce, and the expected vs actual behaviour?");
        }
        return List.copyOf(questions);
    }

    /** {@code METHOD /path} mentions found verbatim in the text, de-duplicated. */
    public static List<String> affectedEndpoints(String text) {
        if (isBlank(text)) {
            return List.of();
        }
        Set<String> endpoints = new LinkedHashSet<>();
        Matcher matcher = ENDPOINT.matcher(text);
        while (matcher.find()) {
            String path = matcher.group(2).replaceAll("[.:]+$", "");
            endpoints.add(matcher.group(1) + " " + path);
        }
        return List.copyOf(endpoints);
    }

    private static boolean isHeadingLine(String trimmed) {
        return trimmed.endsWith(":") && trimmed.length() <= 60 && !trimmed.contains(" ");
    }

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!isBlank(part)) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(part.trim());
            }
        }
        return sb.toString();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
