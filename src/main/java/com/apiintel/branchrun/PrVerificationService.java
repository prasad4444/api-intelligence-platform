package com.apiintel.branchrun;

import com.apiintel.integrations.GitHubDiscoveryService;
import com.apiintel.integrations.IntegrationService;
import com.apiintel.store.RecordStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.Principal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Pull-request verification foundation. Compares the PR head with its base revision,
 * identifies changed files, and suggests linked test cases with an explicit reason for
 * every suggestion. Results are tied to the exact head SHA; when new commits arrive the
 * stale check flags prior results. Reviewers always adjust the selection before a run —
 * nothing executes here.
 */
@Service
public class PrVerificationService {
  private final IntegrationService integrations;
  private final RecordStore store;

  public PrVerificationService(IntegrationService integrations, RecordStore store) {
    this.integrations = integrations;
    this.store = store;
  }

  public ObjectNode preview(String connectionId, String repository, int pullNumber, Principal principal) {
    integrations.authorize(connectionId);
    var config = integrations.config(connectionId);
    if (!"github".equals(config.path("provider").asText())) {
      throw new IllegalArgumentException("Select a GitHub connection");
    }
    String repo = validateRepository(repository);
    if (pullNumber < 1) throw new IllegalArgumentException("Enter a valid pull request number");

    JsonNode pull;
    try {
      pull = integrations.call(config, "GET", "/repos/" + repo + "/pulls/" + pullNumber, null, principal.getName());
    } catch (IllegalArgumentException failure) {
      throw GitHubDiscoveryService.classify(failure);
    }
    String headSha = pull.path("head").path("sha").asText();
    String baseSha = pull.path("base").path("sha").asText();
    if (!headSha.matches("[0-9a-f]{40}") || !baseSha.matches("[0-9a-f]{40}")) {
      throw new IllegalArgumentException("GitHub did not report the pull request revisions");
    }

    // The compare endpoint's base...head syntax contains '..' and is rejected by the
    // connector traversal guard; the pull files API returns the same changed-file set.
    JsonNode comparison;
    try {
      comparison = integrations.call(config, "GET",
          "/repos/" + repo + "/pulls/" + pullNumber + "/files?per_page=100", null, principal.getName());
    } catch (IllegalArgumentException failure) {
      throw GitHubDiscoveryService.classify(failure);
    }

    var changedFiles = new ArrayList<String>();
    for (var file : comparison) {
      String name = file.path("filename").asText();
      if (!name.isBlank() && changedFiles.size() < 300) changedFiles.add(name);
    }

    var out = store.parse("{}");
    out.put("repository", repo);
    out.put("pullNumber", pullNumber);
    out.put("title", pull.path("title").asText());
    out.put("headSha", headSha);
    out.put("baseSha", baseSha);
    var files = out.putArray("changedFiles");
    changedFiles.forEach(files::add);
    out.set("suggestions", suggest(changedFiles));
    return out;
  }

  /** True when the pull request head moved beyond the revision a result is tied to. */
  public boolean stale(String connectionId, String repository, int pullNumber, String resultHeadSha, Principal principal) {
    integrations.authorize(connectionId);
    var config = integrations.config(connectionId);
    String repo = validateRepository(repository);
    JsonNode pull;
    try {
      pull = integrations.call(config, "GET", "/repos/" + repo + "/pulls/" + pullNumber, null, principal.getName());
    } catch (IllegalArgumentException failure) {
      throw GitHubDiscoveryService.classify(failure);
    }
    String current = pull.path("head").path("sha").asText();
    return !current.equals(resultHeadSha);
  }

  /**
   * Suggestion heuristic: case operations are tokenized (GET /api/orders/{id} → "orders");
   * a case is suggested when a changed file path contains one of its significant operation
   * tokens. Every suggestion carries its reason so reviewers can judge relevance.
   */
  com.fasterxml.jackson.databind.JsonNode suggest(List<String> changedFiles) {
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var suggestions = mapper.createArrayNode();
    for (var testCase : store.list("tests")) {
      String operation = testCase.path("operation").asText();
      var tokens = significantTokens(operation);
      if (tokens.isEmpty()) continue;
      for (String file : changedFiles) {
        String lower = file.toLowerCase(Locale.ROOT);
        var matched = tokens.stream().filter(lower::contains).findFirst();
        if (matched.isPresent()) {
          var entry = mapper.createObjectNode();
          entry.put("caseId", testCase.path("id").asText());
          entry.put("title", testCase.path("title").asText());
          entry.put("operation", operation);
          entry.put("reason", "Changed file " + file + " matches operation " + operation);
          suggestions.add(entry);
          break;
        }
      }
    }
    return suggestions;
  }

  static Set<String> significantTokens(String operation) {
    var tokens = new LinkedHashSet<String>();
    String[] parts = operation.split("\\s+");
    if (parts.length < 2) return tokens;
    for (String segment : parts[1].split("/")) {
      String clean = segment.replaceAll("[^a-zA-Z0-9]", "").toLowerCase(Locale.ROOT);
      if (clean.length() >= 4 && !Set.of("api", "v1", "v2", "rest", "http", "json").contains(clean)) {
        tokens.add(clean);
      }
    }
    return tokens;
  }

  private static String validateRepository(String repository) {
    String repo = repository == null ? "" : repository.strip();
    if (!repo.matches("[a-zA-Z0-9-]+/[a-zA-Z0-9_][a-zA-Z0-9_.-]*")) {
      throw new IllegalArgumentException("Enter a GitHub repository as owner/repository");
    }
    return repo;
  }
}
