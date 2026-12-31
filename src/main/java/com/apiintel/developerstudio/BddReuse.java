package com.apiintel.developerstudio;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure BDD step-reuse planning.
 *
 * <p>Existing steps are harvested from feature-file text and from step
 * definition source (Cucumber {@code @Given/@When/@Then} annotations), then
 * normalised so that quoted values, numbers, cucumber expressions
 * ({@code {string}}, {@code {int}}…) and regex capture groups all compare
 * equal. A proposed scenario step is "reused" when its normal form already
 * exists; otherwise it is new work. Duplicates inside the proposal itself are
 * reported separately.</p>
 */
public final class BddReuse {

    public record StepPlan(String step, boolean reused, String matchedExisting) {
    }

    public record Plan(List<StepPlan> steps, int reusedCount, int newCount,
                       List<String> duplicates) {
    }

    private static final Pattern FEATURE_STEP =
            Pattern.compile("^\\s*(?:Given|When|Then|And|But)\\s+(.*\\S)\\s*$",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern ANNOTATION =
            Pattern.compile("@(?:Given|When|Then|And|But)\\s*\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"",
                    Pattern.CASE_INSENSITIVE);

    private BddReuse() {
    }

    /** Normalised existing steps from feature content and/or step-def source. */
    public static Set<String> extractExistingSteps(String featureContent, String stepDefContent) {
        Set<String> steps = new LinkedHashSet<>();
        if (featureContent != null) {
            for (String line : featureContent.split("\\R")) {
                Matcher matcher = FEATURE_STEP.matcher(line);
                if (matcher.matches()) {
                    steps.add(normalize(matcher.group(1)));
                }
            }
        }
        if (stepDefContent != null) {
            Matcher matcher = ANNOTATION.matcher(stepDefContent);
            while (matcher.find()) {
                steps.add(normalize(matcher.group(1).replace("\\\"", "\"")));
            }
        }
        steps.remove("");
        return steps;
    }

    /** Raw step texts (keyword stripped) from feature content, in order. */
    public static List<String> extractScenarioSteps(String featureContent) {
        List<String> steps = new ArrayList<>();
        if (featureContent == null) {
            return steps;
        }
        for (String line : featureContent.split("\\R")) {
            Matcher matcher = FEATURE_STEP.matcher(line);
            if (matcher.matches()) {
                steps.add(matcher.group(1).trim());
            }
        }
        return steps;
    }

    public static Plan plan(List<String> scenarioSteps, String featureContent, String stepDefContent) {
        return plan(scenarioSteps, extractExistingSteps(featureContent, stepDefContent));
    }

    public static Plan plan(List<String> scenarioSteps, Set<String> existingNormalizedSteps) {
        Set<String> existing = existingNormalizedSteps == null ? Set.of() : existingNormalizedSteps;
        List<StepPlan> plans = new ArrayList<>();
        Map<String, Integer> seen = new LinkedHashMap<>();
        int reused = 0;
        if (scenarioSteps != null) {
            for (String raw : scenarioSteps) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                String step = stripKeyword(raw.trim());
                String normalized = normalize(step);
                seen.merge(normalized, 1, Integer::sum);
                boolean isReused = existing.contains(normalized);
                if (isReused) {
                    reused++;
                }
                plans.add(new StepPlan(step, isReused, isReused ? normalized : null));
            }
        }
        List<String> duplicates = new ArrayList<>();
        seen.forEach((normalized, count) -> {
            if (count > 1) {
                duplicates.add(normalized);
            }
        });
        return new Plan(List.copyOf(plans), reused, plans.size() - reused, List.copyOf(duplicates));
    }

    /**
     * Normal form: lower-cased, keyword stripped, quoted strings / numbers /
     * cucumber expressions / regex groups replaced by {@code {}}, punctuation
     * removed, whitespace collapsed.
     */
    public static String normalize(String step) {
        if (step == null) {
            return "";
        }
        String text = stripKeyword(step.trim()).toLowerCase(Locale.ROOT);
        text = text.replaceAll("^\\^", "").replaceAll("\\$$", "");
        text = text.replaceAll("\\(\\.\\*\\?\\)|\\(\\.\\+\\)|\\(\\[\\^[^]]*]\\+\\)|\\(\\\\d\\+\\)", "{}");
        text = text.replaceAll("\\{[^}]*\\}", "{}");
        text = text.replaceAll("\"[^\"]*\"|'[^']*'", "{}");
        text = text.replaceAll("\\b\\d+(\\.\\d+)?\\b", "{}");
        text = text.replaceAll("[^a-z0-9{} ]+", " ");
        return text.replaceAll("\\s+", " ").trim();
    }

    private static String stripKeyword(String step) {
        return step.replaceFirst("(?i)^(given|when|then|and|but)\\s+", "");
    }
}
