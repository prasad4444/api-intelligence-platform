package com.apiintel.branchrun;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Submits one isolated Kubernetes Job per branch run. The job runs the approved runner
 * image with a bounded active deadline, no shared application container, no Docker socket,
 * and no host filesystem. Job names derive from the run id, so submission is idempotent:
 * a duplicate create returns 409 and is treated as already submitted.
 */
@Service
public class KubernetesJobSubmitter {
  private final String apiBase;
  private final String namespace;
  private final String runnerImage;
  private final String serviceAccountToken;
  private final HttpClient http;

  @org.springframework.beans.factory.annotation.Autowired
  public KubernetesJobSubmitter(
      @Value("${BRANCH_RUN_K8S_API:https://kubernetes.default.svc}") String apiBase,
      @Value("${BRANCH_RUN_K8S_NAMESPACE:default}") String namespace,
      @Value("${BRANCH_RUNNER_IMAGE:}") String runnerImage) {
    this(apiBase, namespace, runnerImage, readToken(), HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10)).build());
  }

  KubernetesJobSubmitter(String apiBase, String namespace, String runnerImage,
      String serviceAccountToken, HttpClient http) {
    this.apiBase = apiBase.strip().replaceAll("/+$", "");
    this.namespace = namespace;
    this.runnerImage = runnerImage;
    this.serviceAccountToken = serviceAccountToken;
    this.http = http;
  }

  public boolean available() {
    return !runnerImage.isBlank();
  }

  private static String readToken() {
    try {
      return Files.readString(Path.of("/var/run/secrets/kubernetes.io/serviceaccount/token"),
          StandardCharsets.UTF_8).strip();
    } catch (IOException missing) {
      return "";
    }
  }

  /** Creates the Job for a run. Returns true when the job exists after the call. */
  public boolean submit(String runId, int timeoutSeconds) {
    if (runnerImage.isBlank()) {
      throw new IllegalStateException("BRANCH_RUNNER_IMAGE is not configured; the runner image must be administrator-approved");
    }
    if (!runId.matches("[a-f0-9-]{36}")) {
      throw new IllegalArgumentException("Run id cannot form a safe Kubernetes job name");
    }
    String jobName = "branch-run-" + runId;
    String body = jobSpec(jobName, runId, timeoutSeconds);
    var request = HttpRequest.newBuilder()
        .uri(URI.create(apiBase + "/apis/batch/v1/namespaces/" + namespace + "/jobs"))
        .timeout(Duration.ofSeconds(20))
        .header("Content-Type", "application/json")
        .header("Authorization", "Bearer " + serviceAccountToken)
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build();
    try {
      var response = http.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() == 409) return true; // idempotent: already submitted
      if (response.statusCode() == 201 || response.statusCode() == 200) return true;
      if (response.statusCode() == 401 || response.statusCode() == 403) {
        throw new IllegalStateException("The worker service account cannot create jobs in namespace " + namespace);
      }
      throw new IllegalStateException("Kubernetes job creation failed with HTTP " + response.statusCode());
    } catch (IOException failure) {
      throw new IllegalStateException("The Kubernetes API is unreachable", failure);
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Kubernetes job creation was interrupted", failure);
    }
  }

  /** Deletes the job and its pods, used when a queued or claimed run is cancelled before start. */
  public void delete(String runId) {
    if (runnerImage.isBlank() || !runId.matches("[a-f0-9-]{36}")) return;
    var request = HttpRequest.newBuilder()
        .uri(URI.create(apiBase + "/apis/batch/v1/namespaces/" + namespace + "/jobs/branch-run-" + runId
            + "?propagationPolicy=Background"))
        .timeout(Duration.ofSeconds(20))
        .header("Authorization", "Bearer " + serviceAccountToken)
        .DELETE()
        .build();
    try {
      http.send(request, HttpResponse.BodyHandlers.discarding());
    } catch (IOException | InterruptedException ignored) {
      if (ignored instanceof InterruptedException) Thread.currentThread().interrupt();
    }
  }

  String jobSpec(String jobName, String runId, int timeoutSeconds) {
    // Pods are unprivileged, rootless filesystem where the image allows it, bounded in
    // CPU/memory, and restarted never; the deadline bounds total execution time.
    return """
        {
          "apiVersion": "batch/v1",
          "kind": "Job",
          "metadata": {
            "name": "%s",
            "labels": { "app": "branch-runner", "run-id": "%s" }
          },
          "spec": {
            "activeDeadlineSeconds": %d,
            "backoffLimit": 0,
            "ttlSecondsAfterFinished": 900,
            "template": {
              "metadata": { "labels": { "app": "branch-runner", "run-id": "%s" } },
              "spec": {
                "restartPolicy": "Never",
                "securityContext": {
                  "runAsNonRoot": true,
                  "seccompProfile": { "type": "RuntimeDefault" }
                },
                "containers": [{
                  "name": "runner",
                  "image": "%s",
                  "imagePullPolicy": "IfNotPresent",
                  "env": [
                    { "name": "BRANCH_RUNNER_MODE", "value": "standalone" },
                    { "name": "BRANCH_RUN_ID", "value": "%s" }
                  ],
                  "resources": {
                    "requests": { "cpu": "250m", "memory": "512Mi" },
                    "limits": { "cpu": "2", "memory": "2Gi" }
                  },
                  "securityContext": {
                    "allowPrivilegeEscalation": false,
                    "readOnlyRootFilesystem": true,
                    "capabilities": { "drop": ["ALL"] }
                  }
                }]
              }
            }
          }
        }
        """.formatted(jobName, runId, timeoutSeconds + 120, runId, runnerImage, runId);
  }
}
