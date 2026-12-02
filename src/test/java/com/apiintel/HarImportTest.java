package com.apiintel;

import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.studio.HarImport;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HarImportTest {

  @Test
  void harImportScrubsQueryStringsFormBodiesAndPreviews() {
    String har = "{\"log\":{\"entries\":["
        + "{\"_resourceType\":\"xhr\",\"request\":{\"method\":\"POST\","
        + "\"url\":\"https://app.example.com/api/chat?access_token=live-query-1&next=2\","
        + "\"headers\":[{\"name\":\"Content-Type\",\"value\":\"application/x-www-form-urlencoded\"}],"
        + "\"postData\":{\"text\":\"username=alice&password=hunter2&client_secret=s3&next=2\"}},"
        + "\"response\":{\"status\":200,\"content\":{\"mimeType\":\"application/json\","
        + "\"text\":\"{\\\"access_token\\\":\\\"live-response-1\\\",\\\"answer\\\":\\\"ok\\\"}\"}}},"
        + "{\"_resourceType\":\"fetch\",\"request\":{\"method\":\"GET\","
        + "\"url\":\"https://app.example.com/api/data\","
        + "\"headers\":[{\"name\":\"X-CSRF-Token\",\"value\":\"csrf-live-1\"}]},"
        + "\"response\":{\"status\":200,\"content\":{\"mimeType\":\"text/plain\","
        + "\"text\":\"Bearer abcdefghijklmnopqr and done\"}}}"
        + "]}}";
    var out = HarImport.sanitize(har.getBytes(StandardCharsets.UTF_8));
    assertEquals(2, out.path("kept").asInt());

    var chat = out.path("captures").get(0);
    String chatJson = chat.toString();
    assertFalse(chatJson.contains("live-query-1"), chatJson);
    assertFalse(chatJson.contains("hunter2"), chatJson);
    assertFalse(chatJson.contains("live-response-1"), chatJson);
    assertTrue(chat.path("url").asText().contains("access_token=REDACTED"), chat.toString());
    assertTrue(chat.path("url").asText().contains("next=2"), chat.toString());
    assertEquals("username=alice&next=2", chat.path("body").asText());
    assertTrue(chat.path("responsePreview").asText().contains("\"answer\":\"ok\""), chat.toString());
    assertTrue(out.path("removed").path("queryParams").toString().contains("access_token"));
    assertTrue(out.path("removed").path("bodyFields").toString().contains("password"));
    assertTrue(out.path("removed").path("bodyFields").toString().contains("client_secret"));
    assertTrue(out.path("removed").path("responseFields").toString().contains("responsePreview"));

    // CSRF header name survives (inference needs it); the value does not.
    var data = out.path("captures").get(1);
    assertEquals("REDACTED", data.path("headers").path("x-csrf-token").asText());
    assertFalse(data.toString().contains("csrf-live-1"), data.toString());
    assertFalse(data.path("responsePreview").asText().contains("abcdefghijklmnopqr"), data.toString());
    assertTrue(data.path("responsePreview").asText().contains("Bearer REDACTED"), data.toString());
  }

  @Test
  void harImportKeepsNonSecretQueryParamsAndJsonBodies() {
    String har = "{\"log\":{\"entries\":["
        + "{\"_resourceType\":\"xhr\",\"request\":{\"method\":\"GET\","
        + "\"url\":\"https://app.example.com/api/items?page=2&filter=open\","
        + "\"headers\":[{\"name\":\"Accept\",\"value\":\"application/json\"}]},"
        + "\"response\":{\"status\":200,\"content\":{\"mimeType\":\"application/json\","
        + "\"text\":\"{\\\"items\\\":[1,2]}\"}}}"
        + "]}}";
    var out = HarImport.sanitize(har.getBytes(StandardCharsets.UTF_8));
    var cap = out.path("captures").get(0);
    assertEquals("https://app.example.com/api/items?page=2&filter=open", cap.path("url").asText());
    assertEquals("{\"items\":[1,2]}", cap.path("responsePreview").asText());
    assertEquals(0, out.path("removed").path("queryParams").size());
    assertEquals(0, out.path("removed").path("responseFields").size());
  }

  @Test
  void harImportStillRejectsInvalidInput() {
    assertThrows(IllegalArgumentException.class, () -> HarImport.sanitize(new byte[0]));
    assertThrows(IllegalArgumentException.class,
        () -> HarImport.sanitize("not json".getBytes(StandardCharsets.UTF_8)));
    assertThrows(IllegalArgumentException.class,
        () -> HarImport.sanitize("{\"log\":{}}".getBytes(StandardCharsets.UTF_8)));
  }
}
