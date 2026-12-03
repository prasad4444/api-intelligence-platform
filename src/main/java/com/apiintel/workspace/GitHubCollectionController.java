package com.apiintel.workspace;

import com.apiintel.integrations.IntegrationService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.stream.Collectors;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/utilities")
@PreAuthorize("isAuthenticated()")
public class GitHubCollectionController {

  private static final int MAX_FILE_BYTES = 256 * 1024;
  private final IntegrationService integrations;
  private final SpecService specs;

  public GitHubCollectionController(IntegrationService integrations, SpecService specs) {
    this.integrations = integrations;
    this.specs = specs;
  }

  public record Source(String connectionId, String repository, String ref, String path) {}

  @PostMapping("/github-postman")
  public ObjectNode collection(@RequestBody Source input, Principal principal) {
    String repository = clean(input.repository());
    String path = clean(input.path());
    String ref = clean(input.ref());
    String extension = path.toLowerCase(Locale.ROOT);
    if (!repository.matches("[a-zA-Z0-9-]+/[a-zA-Z0-9_][a-zA-Z0-9_.-]*")) {
      throw new IllegalArgumentException("Enter a GitHub repository as owner/repository");
    }
    if (path.length() > 1024 || ref.length() > 256 ||
        Arrays.stream(path.split("/", -1)).anyMatch(segment ->
            segment.isBlank() || segment.equals(".") || segment.equals("..") || segment.indexOf('\\') >= 0)) {
      throw new IllegalArgumentException("Enter a repository-relative file path and a valid Git ref");
    }
    boolean spring = extension.endsWith(".java");
    if (!spring && !extension.endsWith(".yaml") && !extension.endsWith(".yml") && !extension.endsWith(".json")) {
      throw new IllegalArgumentException("Choose an OpenAPI 3 YAML/JSON file or a Spring Java controller");
    }

    String id = clean(input.connectionId());
    if (id.isEmpty()) throw new IllegalArgumentException("Select a GitHub connection");
    integrations.authorize(id);
    var config = integrations.config(id);
    if (!"github".equals(config.path("provider").asText())) {
      throw new IllegalArgumentException("Select a GitHub connection");
    }

    String encodedPath = Arrays.stream(path.split("/")).map(GitHubCollectionController::encode)
        .collect(Collectors.joining("/"));
    String endpoint = "/repos/" + repository + "/contents/" + encodedPath;
    if (!ref.isEmpty()) endpoint += "?ref=" + encode(ref);
    var file = integrations.call(config, "GET", endpoint, null, principal.getName());
    if (!"file".equals(file.path("type").asText()) || !"base64".equals(file.path("encoding").asText())) {
      throw new IllegalArgumentException("GitHub must return a regular file with inline content");
    }
    String content = file.path("content").asText();
    if (file.path("size").asLong() > MAX_FILE_BYTES || content.length() > MAX_FILE_BYTES * 2) {
      throw new IllegalArgumentException("Choose a source file of 256 KiB or less");
    }
    byte[] decoded = Base64.getDecoder().decode(content.replaceAll("\\s", ""));
    if (decoded.length > MAX_FILE_BYTES) throw new IllegalArgumentException("Choose a source file of 256 KiB or less");
    String source = new String(decoded, StandardCharsets.UTF_8);
    ObjectNode collection = spring
        ? SpringPostmanCollection.generate(source, path.substring(path.lastIndexOf('/') + 1, path.length() - 5))
        : specs.collection(specs.parse(source));
    if (collection.path("item").isEmpty()) {
      throw new IllegalArgumentException("The file contains no supported HTTP operations");
    }
    return collection;
  }

  private static String clean(String value) {
    return value == null ? "" : value.strip();
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }
}
