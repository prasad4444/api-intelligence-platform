package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.integrations.AiChat;
import com.apiintel.security.CaptureSanitizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class CaptureSanitizerTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final String JWT =
      "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJl";
  private static final String LONG_HEX =
      "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0";

  // ------------------------------------------------------------ headers

  @Test
  void headersDropSecretsButKeepCsrfName() {
    var headers = JSON.createObjectNode();
    headers.put("Authorization", "Bearer live-token");
    headers.put("Cookie", "s=1");
    headers.put("X-Api-Key", "k");
    headers.put("Sec-Fetch-Site", "same-origin");
    headers.put("Proxy-Authorization", "Basic abc");
    headers.put("X-Csrf-Token", "csrf-value");
    headers.put("Content-Type", "application/json");
    var removed = CaptureSanitizer.sanitizeHeaders(headers);
    assertFalse(headers.has("Authorization"));
    assertFalse(headers.has("Cookie"));
    assertFalse(headers.has("X-Api-Key"));
    assertFalse(headers.has("Sec-Fetch-Site"));
    assertFalse(headers.has("Proxy-Authorization"));
    assertEquals("REDACTED", headers.path("X-Csrf-Token").asText());
    assertEquals("application/json", headers.path("Content-Type").asText());
    assertTrue(removed.contains("authorization"));
    assertTrue(removed.contains("x-csrf-token"));
  }

  @Test
  void isSensitiveHeaderMatchesPrefixes() {
    assertTrue(CaptureSanitizer.isSensitiveHeader("Authorization"));
    assertTrue(CaptureSanitizer.isSensitiveHeader("set-cookie"));
    assertTrue(CaptureSanitizer.isSensitiveHeader("sec-ch-ua"));
    assertTrue(CaptureSanitizer.isSensitiveHeader("proxy-authenticate"));
    assertFalse(CaptureSanitizer.isSensitiveHeader("x-csrf-token"));
    assertFalse(CaptureSanitizer.isSensitiveHeader("content-type"));
  }

  // ------------------------------------------------------------ URLs

  @Test
  void scrubUrlRedactsSecretParamsAndKeepsTheRest() {
    String url = "https://app.example.com/api/chat?access_token=live-token-1&next=2&api_key=k#frag";
    String scrubbed = CaptureSanitizer.scrubUrl(url);
    assertTrue(scrubbed.contains("access_token=REDACTED"), scrubbed);
    assertTrue(scrubbed.contains("api_key=REDACTED"), scrubbed);
    assertTrue(scrubbed.contains("next=2"), scrubbed);
    assertTrue(scrubbed.endsWith("#frag"), scrubbed);
    assertFalse(scrubbed.contains("live-token-1"));
    assertEquals("https://app.example.com/no-query", CaptureSanitizer.scrubUrl("https://app.example.com/no-query"));
    // Idempotent: scrubbing twice changes nothing the second time.
    assertEquals(scrubbed, CaptureSanitizer.scrubUrl(scrubbed));
  }

  @Test
  void scrubUrlRedactsSecretLookingValuesUnderInnocentNames() {
    String scrubbed = CaptureSanitizer.scrubUrl(
        "https://app.example.com/api?session=" + LONG_HEX + "&page=1");
    assertTrue(scrubbed.contains("session=REDACTED"), scrubbed);
    assertTrue(scrubbed.contains("page=1"), scrubbed);
  }

  // ------------------------------------------------------------ value shape

  @Test
  void looksLikeSecretFlagsLiveSecretsOnly() {
    assertTrue(CaptureSanitizer.looksLikeSecret("Bearer live-token-value"));
    assertTrue(CaptureSanitizer.looksLikeSecret("Basic dXNlcjpwYXNz"));
    assertTrue(CaptureSanitizer.looksLikeSecret(JWT));
    assertTrue(CaptureSanitizer.looksLikeSecret("sk-proj-abcdef123456"));
    assertTrue(CaptureSanitizer.looksLikeSecret("ghp_abcdefghij1234567890"));
    assertTrue(CaptureSanitizer.looksLikeSecret(LONG_HEX));
    assertTrue(CaptureSanitizer.looksLikeSecret("https://user:hunter2@app.example.com/api"));

    assertFalse(CaptureSanitizer.looksLikeSecret("hello world"));
    assertFalse(CaptureSanitizer.looksLikeSecret("conv-9"));
    assertFalse(CaptureSanitizer.looksLikeSecret("123e4567-e89b-12d3-a456-426614174000"));
    assertFalse(CaptureSanitizer.looksLikeSecret("{{prompt}}"));
    assertFalse(CaptureSanitizer.looksLikeSecret("{{vault:credential}}"));
    assertFalse(CaptureSanitizer.looksLikeSecret("{{conversationId}}"));
    assertFalse(CaptureSanitizer.looksLikeSecret("en"));
    assertFalse(CaptureSanitizer.looksLikeSecret("gpt-4o"));
    assertFalse(CaptureSanitizer.looksLikeSecret(""));
    assertFalse(CaptureSanitizer.looksLikeSecret(null));
  }

  @Test
  void credentialFieldNames() {
    assertTrue(CaptureSanitizer.isCredentialFieldName("password"));
    assertTrue(CaptureSanitizer.isCredentialFieldName("authToken"));
    assertTrue(CaptureSanitizer.isCredentialFieldName("sessionId"));
    assertTrue(CaptureSanitizer.isCredentialFieldName("clientSecret"));
    assertTrue(CaptureSanitizer.isCredentialFieldName("apiKey"));
    assertTrue(CaptureSanitizer.isCredentialFieldName("code"));
    assertTrue(CaptureSanitizer.isCredentialFieldName("access_token"));
    // Ambiguous "code" as a segment is NOT enough on its own.
    assertFalse(CaptureSanitizer.isCredentialFieldName("languageCode"));
    assertFalse(CaptureSanitizer.isCredentialFieldName("countryCode"));
    assertFalse(CaptureSanitizer.isCredentialFieldName("message"));
    assertFalse(CaptureSanitizer.isCredentialFieldName("conversationId"));
    assertFalse(CaptureSanitizer.isCredentialFieldName("prompt"));
  }

  // ------------------------------------------------------------ bodies

  @Test
  void sanitizeBodyJsonDropsSecretFieldsAndSecretValues() {
    var removed = new LinkedHashSet<String>();
    String out = CaptureSanitizer.sanitizeBody(
        "{\"prompt\":\"hi\",\"password\":\"hunter2\",\"nested\":{\"apiKey\":\"x\"},"
            + "\"requestId\":\"" + LONG_HEX + "\",\"count\":3}",
        removed);
    assertFalse(out.contains("hunter2"), out);
    assertFalse(out.contains("password"), out);
    assertFalse(out.contains("apiKey"), out);
    assertFalse(out.contains(LONG_HEX), out);
    assertTrue(out.contains("\"prompt\":\"hi\""), out);
    assertTrue(out.contains("\"count\":3"), out);
    assertTrue(removed.stream().anyMatch(p -> p.contains("password")));
    assertTrue(removed.stream().anyMatch(p -> p.contains("requestId")));
  }

  @Test
  void sanitizeBodyFormDropsSecretPairs() {
    var removed = new LinkedHashSet<String>();
    String out = CaptureSanitizer.sanitizeBody(
        "username=alice&password=hunter2&client_secret=s3&next=2", removed);
    assertEquals("username=alice&next=2", out);
    assertTrue(removed.contains("password"));
    assertTrue(removed.contains("client_secret"));
    // Opaque non-JSON, non-form text passes through unchanged.
    assertEquals("just some text", CaptureSanitizer.sanitizeBody("just some text"));
    // A bare secret body becomes REDACTED.
    assertEquals("REDACTED", CaptureSanitizer.sanitizeBody("Bearer live-token-value"));
  }

  @Test
  void scrubTextMasksTokensInFreeText() {
    String out = CaptureSanitizer.scrubText(
        "failed with Authorization: Bearer abcdefghijklmnop and token " + JWT);
    assertFalse(out.contains("abcdefghijklmnop"), out);
    assertFalse(out.contains(JWT), out);
    assertTrue(out.contains("Bearer REDACTED"), out);
    assertEquals("plain text", CaptureSanitizer.scrubText("plain text"));
  }

  // ------------------------------------------------------------ captures

  @Test
  void storeCaptureWithoutVaultDropsSecretsAndKeepsShape() {
    var capture = JSON.createObjectNode();
    capture.put("method", "POST");
    capture.put("url", "https://app.example.com/api/chat?access_token=live-1&next=2");
    capture.put("query", "access_token=live-1&next=2");
    var headers = capture.putObject("headers");
    headers.put("authorization", "Bearer live-2");
    headers.put("content-type", "application/json");
    capture.put("cookieHeader", "session=live-3");
    capture.put("body", "{\"password\":\"hunter2\",\"message\":\"hi\"}");
    capture.put("status", 200);
    capture.put("responsePreview", "{\"access_token\":\"resp-live-4\",\"answer\":\"ok\"}");

    var stored = CaptureSanitizer.storeCapture(capture, null, null, null);
    String json = stored.toString();
    assertFalse(json.contains("live-1"), json);
    assertFalse(json.contains("live-2"), json);
    assertFalse(json.contains("live-3"), json);
    assertFalse(json.contains("hunter2"), json);
    assertFalse(json.contains("resp-live-4"), json);
    assertFalse(stored.has("sensitiveBody"));
    assertFalse(stored.has("cookieHeader"));
    assertFalse(stored.has("bodyRef"));
    assertFalse(stored.has("cookieRef"));
    assertTrue(stored.path("url").asText().contains("access_token=REDACTED"));
    assertTrue(stored.path("url").asText().contains("next=2"));
    assertTrue(stored.path("bodyPreview").asText().contains("\"message\":\"hi\""));
    assertTrue(stored.path("responsePreview").asText().contains("\"answer\":\"ok\""));
    assertTrue(stored.path("sanitized").asBoolean());
  }

  @Test
  void redactStoredRecordStripsLegacySecretsButKeepsRefs() {
    var record = JSON.createObjectNode();
    record.put("id", "r1");
    record.put("url", "https://app.example.com/api?token=live-1");
    record.put("sensitiveBody", "{\"password\":\"hunter2\"}");
    record.put("cookieHeader", "session=live-2");
    record.put("bodyRef", "capture-body-abc");
    record.put("bodyStored", true);
    record.putObject("headers").put("authorization", "Bearer live-3");
    var view = CaptureSanitizer.redactStoredRecord(record);
    String json = view.toString();
    assertFalse(json.contains("live-1"), json);
    assertFalse(json.contains("live-2"), json);
    assertFalse(json.contains("live-3"), json);
    assertFalse(json.contains("hunter2"), json);
    assertFalse(view.has("sensitiveBody"));
    assertFalse(view.has("cookieHeader"));
    assertEquals("capture-body-abc", view.path("bodyRef").asText());
    assertTrue(view.path("bodyStored").asBoolean());
    // The input is not mutated.
    assertTrue(record.has("sensitiveBody"));
  }

  @Test
  void sanitizeActionDropsValuesAndScrubsUrls() {
    var action = JSON.createObjectNode();
    action.put("type", "input");
    action.put("locator", "#password");
    action.put("value", "hunter2");
    action.put("url", "https://app.example.com/a?access_token=live-1");
    var safe = CaptureSanitizer.sanitizeAction(action);
    assertFalse(safe.has("value"));
    assertFalse(safe.toString().contains("hunter2"));
    assertFalse(safe.toString().contains("live-1"));
    assertTrue(action.has("value"));
  }

  // ------------------------------------------------------------ templates

  @Test
  void findTemplateSecretsFlagsNamesAndValues() {
    ObjectNode config = JSON.createObjectNode();
    var template = config.putObject("aiRequestTemplate");
    template.put("prompt", "{{prompt}}");
    template.put("languageCode", "en");
    assertTrue(CaptureSanitizer.findTemplateSecrets(config).isEmpty());

    template.put("password", "hunter2");
    List<String> found = CaptureSanitizer.findTemplateSecrets(config);
    assertEquals(List.of("/aiRequestTemplate/password"), found);

    template.remove("password");
    template.put("authToken", JWT);
    found = CaptureSanitizer.findTemplateSecrets(config);
    assertEquals(List.of("/aiRequestTemplate/authToken"), found);

    template.remove("authToken");
    template.put("sid", LONG_HEX);
    found = CaptureSanitizer.findTemplateSecrets(config);
    assertEquals(List.of("/aiRequestTemplate/sid"), found);

    template.remove("sid");
    config.put("chatPath", "/api/chat?api_key=live-1");
    found = CaptureSanitizer.findTemplateSecrets(config);
    assertEquals(1, found.size());
    assertTrue(found.get(0).startsWith("/chatPath"), found.toString());
  }

  @Test
  void scrubInferredDropsSecretsAndReportsThem() {
    var inferred = JSON.createObjectNode();
    var template = inferred.putObject("aiRequestTemplate");
    template.put("prompt", "{{prompt}}");
    template.put("password", "hunter2");
    template.put("authToken", JWT);
    template.put("model", "gpt-4o");
    var steps = inferred.putArray("steps");
    var step = steps.addObject();
    step.put("method", "POST").put("path", "/api/chat");
    step.putObject("template").put("sid", LONG_HEX).put("text", "{{prompt}}");
    inferred.putArray("notes");

    int removed = CaptureSanitizer.scrubInferred(inferred);
    assertEquals(3, removed);
    String json = inferred.toString();
    assertFalse(json.contains("hunter2"), json);
    assertFalse(json.contains(JWT), json);
    assertFalse(json.contains(LONG_HEX), json);
    assertTrue(inferred.path("aiRequestTemplate").path("prompt").asText().contains("{{prompt}}"));
    assertEquals("gpt-4o", inferred.path("aiRequestTemplate").path("model").asText());
    assertEquals("{{prompt}}", steps.get(0).path("template").path("text").asText());
    assertEquals(3, inferred.path("sanitized").path("removedCount").asInt());
    assertTrue(inferred.path("notes").toString().contains("credential-shaped"));
  }

  @Test
  void aiChatTemplateCheckRejectsBroadenedSecrets() {
    ObjectNode config = JSON.createObjectNode();
    config.put("aiMethod", "POST");
    config.put("chatPath", "/chat");
    config.put("aiResponsePointer", "/answer");
    config.set("aiRequestTemplate", JSON.createObjectNode().put("input", "{{prompt}}"));
    assertNotNull(AiChat.request(config, "hi"));

    // Exact credential name (old behaviour, still rejected).
    config.set("aiRequestTemplate",
        JSON.createObjectNode().put("input", "{{prompt}}").put("password", "hunter2"));
    assertThrows(IllegalArgumentException.class, () -> AiChat.request(config, "hi"));

    // Live-secret-looking value under an innocent name (new behaviour).
    config.set("aiRequestTemplate",
        JSON.createObjectNode().put("input", "{{prompt}}").put("sid", LONG_HEX));
    assertThrows(IllegalArgumentException.class, () -> AiChat.request(config, "hi"));

    // Innocuous short value under an ambiguous name is fine.
    config.set("aiRequestTemplate", JSON.createObjectNode()
        .put("input", "{{prompt}}").put("languageCode", "en"));
    assertNotNull(AiChat.request(config, "hi"));
  }
}
