package com.apiintel.branchrun;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.http.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class KubernetesJobSubmitterTest {
  WireMockServer server;
  KubernetesJobSubmitter submitter;
  final String runId = "01234567-89ab-cdef-0123-456789abcdef";

  @BeforeEach
  void setup() {
    server = new WireMockServer(0);
    server.start();
    submitter = new KubernetesJobSubmitter(server.baseUrl(), "platform", "runner:image", "token",
        HttpClient.newHttpClient());
  }

  @AfterEach
  void stop() {
    if (server != null) server.stop();
  }

  @Test
  void createsIsolatedJobWithBoundedResourcesAndRunnerMode() {
    server.stubFor(post(urlEqualTo("/apis/batch/v1/namespaces/platform/jobs"))
        .willReturn(aResponse().withStatus(201).withBody("{}")));
    assertTrue(submitter.submit(runId, 900));
    server.verify(postRequestedFor(urlEqualTo("/apis/batch/v1/namespaces/platform/jobs"))
        .withHeader("Authorization", equalTo("Bearer token")));
    var request = server.findRequestsMatching(
        com.github.tomakehurst.wiremock.matching.RequestPatternBuilder.allRequests().build())
        .getRequests().get(0);
    String body = request.getBodyAsString();
    assertTrue(body.contains("\"name\": \"branch-run-" + runId + "\""));
    assertTrue(body.contains("\"restartPolicy\": \"Never\""));
    assertTrue(body.contains("\"runAsNonRoot\": true"));
    assertTrue(body.contains("\"allowPrivilegeEscalation\": false"));
    assertTrue(body.contains("\"readOnlyRootFilesystem\": true"));
    assertTrue(body.contains("\"activeDeadlineSeconds\": 1020"));
    assertTrue(body.contains("\"backoffLimit\": 0"));
    assertTrue(body.contains("BRANCH_RUNNER_MODE"));
    assertTrue(body.contains("\"memory\": \"2Gi\""));
    assertFalse(body.contains("hostPath"), "jobs must never mount the host filesystem");
    assertFalse(body.contains("docker.sock"), "jobs must never share the Docker socket");
  }

  @Test
  void duplicateSubmissionIsIdempotent() {
    server.stubFor(post(urlEqualTo("/apis/batch/v1/namespaces/platform/jobs"))
        .willReturn(aResponse().withStatus(409).withBody("{}")));
    assertTrue(submitter.submit(runId, 900));
  }

  @Test
  void permissionAndApiFailuresAreDistinct() {
    server.stubFor(post(urlEqualTo("/apis/batch/v1/namespaces/platform/jobs"))
        .willReturn(aResponse().withStatus(403).withBody("{}")));
    var failure = assertThrows(IllegalStateException.class, () -> submitter.submit(runId, 900));
    assertTrue(failure.getMessage().contains("service account"));

    server.stop();
    var unreachable = assertThrows(IllegalStateException.class, () -> submitter.submit(runId, 900));
    assertTrue(unreachable.getMessage().contains("unreachable"));
  }

  @Test
  void rejectsMissingRunnerImageAndUnsafeRunIds() {
    var unconfigured = new KubernetesJobSubmitter(server.baseUrl(), "platform", "", "token",
        HttpClient.newHttpClient());
    assertFalse(unconfigured.available());
    assertThrows(IllegalStateException.class, () -> unconfigured.submit(runId, 900));
    assertThrows(IllegalArgumentException.class, () -> submitter.submit("bad name", 900));
  }
}
