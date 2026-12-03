package com.apiintel.studio;

import com.apiintel.security.CaptureSanitizer;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Declarative browser UI operations (§12).
 *
 * <p>Network inference is not sufficient for some internal applications,
 * so a connector may also carry executable UI-operation steps — navigate,
 * wait, locate, enter, click, wait-for-completion, extract, download an
 * approved artifact, or request user interaction. Steps are declarative
 * data, validated here; they execute through the typed
 * {@link BrowserLauncher.BrowserHandle} operations only. There is no
 * step type for arbitrary JavaScript — a step carrying a {@code script}
 * or {@code evaluate} field is rejected, because the platform must not
 * expose general-purpose browser JavaScript execution as an automation
 * capability.
 *
 * <p>Selectors: stable selectors are preferred (accessible roles,
 * accessible names/labels, stable ids). A step with a brittle selector
 * (positional CSS, XPath) is not rejected outright — some internal apps
 * have nothing better — but it is recorded with a stability warning so
 * the engineer sees it at review time. XPath is rejected: it encodes
 * arbitrary DOM traversal and is the least stable form.
 *
 * <p>Values: an {@code enter} value must be a {@code {{...}}} placeholder
 * (resolved from the run's inputs at run time) or a literal that does not
 * look like a secret. A literal that looks like a live secret is
 * rejected at save time — credentials belong in the connection
 * credential/session, never in a stored step.
 */
public final class UiOperation {

  public static final int MAX_STEPS = 50;
  public static final int DEFAULT_TIMEOUT_MS = 10_000;
  public static final int MIN_TIMEOUT_MS = 1_000;
  public static final int MAX_TIMEOUT_MS = 60_000;

  /** Step kinds, in the §12 order. */
  public static final Set<String> KINDS = Set.of(
      "navigate", "wait", "locate", "enter", "click", "waitFor",
      "extract", "download", "requestUserInteraction");

  /** Kinds that change provider state (skipped by dry runs). */
  public static final Set<String> MUTATING_KINDS = Set.of("enter", "click", "download");

  private UiOperation() {}

  /** True when the kind changes provider state. */
  public static boolean isMutating(String kind) {
    return MUTATING_KINDS.contains(kind);
  }

  /**
   * Validates a steps array. Returns the list of problems (empty means
   * valid). Problems are human-readable strings; no step content is ever
   * echoed back beyond field names and selector text.
   */
  public static List<String> validateSteps(JsonNode steps) {
    var problems = new ArrayList<String>();
    if (steps == null || steps.isMissingNode() || !steps.isArray()) {
      problems.add("steps must be an array");
      return problems;
    }
    if (steps.isEmpty()) problems.add("at least one step is required");
    if (steps.size() > MAX_STEPS) problems.add("at most " + MAX_STEPS + " steps are allowed");
    int i = 0;
    for (JsonNode step : steps) {
      String at = "step " + (i + 1);
      if (!step.isObject()) {
        problems.add(at + ": must be an object");
        i++;
        continue;
      }
      if (step.has("script") || step.has("evaluate") || step.has("javascript")) {
        problems.add(at + ": arbitrary JavaScript execution is not an allowed step");
      }
      String kind = step.path("kind").asText("");
      if (!KINDS.contains(kind)) {
        problems.add(at + ": unknown kind '" + kind + "' (allowed: "
            + String.join(", ", KINDS.stream().sorted().toList()) + ")");
        i++;
        continue;
      }
      switch (kind) {
        case "navigate", "download" -> {
          String url = step.path("url").asText("");
          if (url.isBlank()) problems.add(at + ": url is required");
          else if (!url.startsWith("http://") && !url.startsWith("https://") && !url.startsWith("{{")) {
            problems.add(at + ": url must be http(s) or a {{...}} placeholder");
          }
        }
        case "wait" -> {
          // Selector optional: without one, waits for page readiness.
          if (step.hasNonNull("selector")) checkSelector(step.path("selector").asText(""), at, problems);
        }
        case "locate", "click", "extract", "waitFor" -> {
          String selector = step.path("selector").asText("");
          if (selector.isBlank()) problems.add(at + ": selector is required");
          else checkSelector(selector, at, problems);
        }
        case "enter" -> {
          String selector = step.path("selector").asText("");
          if (selector.isBlank()) problems.add(at + ": selector is required");
          else checkSelector(selector, at, problems);
          String value = step.path("value").asText("");
          if (value.isBlank()) problems.add(at + ": value is required");
          else if (!CaptureSanitizer.isPlaceholder(value) && CaptureSanitizer.looksLikeSecret(value)) {
            problems.add(at + ": value looks like a live secret — use a {{...}} placeholder "
                + "resolved from run inputs, never a literal credential");
          }
        }
        case "requestUserInteraction" -> {
          if (step.path("prompt").asText("").isBlank()) problems.add(at + ": prompt is required");
        }
        default -> { }
      }
      if (kind.equals("extract") && step.path("name").asText("").isBlank()) {
        problems.add(at + ": name (output key) is required for extract steps");
      }
      if (step.has("timeoutMs") && !step.path("timeoutMs").isIntegralNumber()) {
        problems.add(at + ": timeoutMs must be an integer number of milliseconds");
      } else if (step.has("timeoutMs")) {
        long timeout = step.path("timeoutMs").asLong();
        if (timeout < MIN_TIMEOUT_MS || timeout > MAX_TIMEOUT_MS) {
          problems.add(at + ": timeoutMs must be between " + MIN_TIMEOUT_MS + " and " + MAX_TIMEOUT_MS);
        }
      }
      i++;
    }
    return problems;
  }

  /**
   * Stability warnings for a steps array (not validation failures): a
   * brittle selector does not block saving, but the engineer sees the
   * warning at review time. XPath is a hard failure, not a warning —
   * see {@link #validateSteps}.
   */
  public static List<String> warnings(JsonNode steps) {
    var out = new ArrayList<String>();
    if (steps == null || !steps.isArray()) return out;
    int i = 0;
    for (JsonNode step : steps) {
      int stepNumber = ++i;
      if (step.hasNonNull("selector")) {
        String selector = step.path("selector").asText("");
        selectorWarning(selector).ifPresent(w -> out.add("step " + stepNumber + ": " + w));
      }
    }
    return out;
  }
  /** Per-step timeout in ms (default {@link #DEFAULT_TIMEOUT_MS}). */
  public static int timeoutMs(JsonNode step) {
    if (step.has("timeoutMs") && step.path("timeoutMs").isIntegralNumber()) {
      return (int) Math.min(MAX_TIMEOUT_MS, Math.max(MIN_TIMEOUT_MS, step.path("timeoutMs").asLong()));
    }
    return DEFAULT_TIMEOUT_MS;
  }

  /**
   * True for a stable selector: Playwright role selectors
   * ({@code role=…}), label selectors ({@code label=…}), test ids
   * ({@code [data-testid=…]}) or element ids ({@code #id}).
   */
  public static boolean isStableSelector(String selector) {
    if (selector == null) return false;
    String s = selector.trim();
    return s.startsWith("role=") || s.startsWith("label=") || s.startsWith("text=")
        || s.contains("[data-testid=") || (s.startsWith("#") && !s.contains(" "));
  }

  /**
   * Stability warning for a selector, or empty when the selector is
   * stable. XPath is rejected (not warned) by {@link #validateSteps}.
   */
  public static Optional<String> selectorWarning(String selector) {
    if (selector == null || selector.isBlank()) return Optional.empty();
    if (isStableSelector(selector)) return Optional.empty();
    return Optional.of("Prefer a stable selector (role=…, label=…, [data-testid=…] or #id) — '"
        + selector + "' may break when the app changes.");
  }

  private static void checkSelector(String selector, String at, List<String> problems) {
    if (selector.startsWith("xpath=") || selector.startsWith("//")) {
      problems.add(at + ": XPath selectors are not allowed — use role=, label=, [data-testid=…], #id or CSS");
    }
    // A merely brittle selector is a warning (see warnings()), not a failure.
  }

  /**
   * Substitutes {@code {{name}}} placeholders from run inputs. An
   * unknown placeholder fails the run loudly instead of being sent to
   * the provider as a literal.
   */
  public static String substitute(String value, Map<String, String> inputs) {
    if (value == null) return "";
    String out = value;
    int start = out.indexOf("{{");
    while (start >= 0) {
      int end = out.indexOf("}}", start + 2);
      if (end < 0) break;
      String name = out.substring(start + 2, end).trim();
      String replacement = inputs.get(name);
      if (replacement == null) {
        throw new IllegalArgumentException("Unknown placeholder {{"
            + name + "}} — pass it in the run inputs");
      }
      out = out.substring(0, start) + replacement + out.substring(end + 2);
      start = out.indexOf("{{", start + replacement.length());
    }
    return out;
  }
}
