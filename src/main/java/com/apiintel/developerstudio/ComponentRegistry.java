package com.apiintel.developerstudio;

import com.apiintel.developerstudio.Models.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure component validation and branch / PR naming rules.
 */
public final class ComponentRegistry {

    public static final String DEFAULT_RELEASE_PATTERN = "release/{fixVersion}";

    private ComponentRegistry() {
    }

    /**
     * Outcome of resolving a release branch. {@code resolved} is the branch
     * name the pattern produces; {@code exists} says whether it is among the
     * known branches; {@code suggestion} is what to use or create next (an
     * existing branch that looks like the right release, otherwise the
     * resolved name to create); {@code message} explains the result.
     */
    public record BranchResolution(String resolved, boolean exists, String suggestion, String message) {
    }

    /** Validation errors for a component; empty list means valid. */
    public static List<String> validate(Component component) {
        List<String> errors = new ArrayList<>();
        if (component == null) {
            errors.add("component is required");
            return errors;
        }
        if (isBlank(component.name())) {
            errors.add("name is required");
        }
        if (isBlank(component.repoUrl())) {
            errors.add("repoUrl is required");
        } else if (!component.repoUrl().contains("://") && !component.repoUrl().startsWith("git@")) {
            errors.add("repoUrl must be a URL or git@ SSH address");
        }
        if (isBlank(component.defaultBranch())) {
            errors.add("defaultBranch is required");
        }
        String pattern = component.releaseBranchPattern();
        if (!isBlank(pattern) && !pattern.contains("{fixVersion}") && !pattern.contains("{version}")) {
            errors.add("releaseBranchPattern must contain {fixVersion} (or {version})");
        }
        return errors;
    }

    public static void requireValid(Component component) {
        List<String> errors = validate(component);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
    }

    /**
     * Resolve the release branch for a fix version against the branches that
     * actually exist. Never invents existence: when the resolved branch is
     * missing, {@code exists} is false and the suggestion is either a likely
     * existing release branch for that version or the name to create.
     */
    public static BranchResolution resolveReleaseBranch(String pattern, String fixVersion,
                                                        Set<String> existingBranches) {
        if (isBlank(fixVersion)) {
            throw new IllegalArgumentException("fixVersion is required");
        }
        String effectivePattern = isBlank(pattern) ? DEFAULT_RELEASE_PATTERN : pattern.trim();
        String version = fixVersion.trim();
        String resolved = effectivePattern
                .replace("{fixVersion}", version)
                .replace("{version}", version);
        Set<String> existing = existingBranches == null ? Set.of() : existingBranches;

        if (existing.contains(resolved)) {
            return new BranchResolution(resolved, true, resolved,
                    "Release branch " + resolved + " exists.");
        }
        // Fallback suggestion: an existing branch that mentions this version
        // and looks like a release branch.
        String likely = null;
        for (String branch : existing) {
            if (branch != null && branch.contains(version)
                    && branch.toLowerCase(Locale.ROOT).contains("release")) {
                if (likely == null || branch.length() < likely.length()) {
                    likely = branch;
                }
            }
        }
        if (likely != null) {
            return new BranchResolution(resolved, false, likely,
                    "Release branch " + resolved + " does not exist; " + likely
                            + " looks like the release branch for " + version + ". Confirm before using it.");
        }
        return new BranchResolution(resolved, false, resolved,
                "Release branch " + resolved + " does not exist yet; create it from the default branch"
                        + " (requires approval) or correct the pattern/fix version.");
    }

    /** {@code feature/<story-key>-<title-slug>}, slug capped for sanity. */
    public static String featureBranch(String storyKey, String title) {
        String key = isBlank(storyKey) ? "story" : storyKey.trim().toLowerCase(Locale.ROOT);
        String slug = slugify(title);
        String branch = slug.isEmpty() ? "feature/" + key : "feature/" + key + "-" + slug;
        return branch.length() > 100 ? branch.substring(0, 100).replaceAll("-+$", "") : branch;
    }

    /** {@code [STORY-KEY] Title} (or just the title when no key is known). */
    public static String prTitle(String storyKey, String title) {
        String cleanTitle = isBlank(title) ? "Developer Studio change" : title.trim();
        if (isBlank(storyKey)) {
            return cleanTitle;
        }
        return "[" + storyKey.trim().toUpperCase(Locale.ROOT) + "] " + cleanTitle;
    }

    static String slugify(String text) {
        if (text == null) {
            return "";
        }
        String slug = text.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.length() > 60) {
            slug = slug.substring(0, 60).replaceAll("-+$", "");
        }
        return slug;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
