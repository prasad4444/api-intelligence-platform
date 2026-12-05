package com.apiintel.chat;

import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.studio.BrowserLauncher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/**
 * D6: browser-backed replay navigates to the connection's baseUrl before
 * fetching, and resolves a relative chatPath against it — so the fetch
 * targets the provider origin instead of about:blank.
 */
class BrowserReplayAdapterTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  static class RecordingLauncher implements BrowserLauncher {
    final List<String> navigated = new ArrayList<>();
    final List<String> scripts = new ArrayList<>();
    Object evalResult = "{\"answer\":\"hello\"}";

    @Override
    public BrowserHandle open(OpenRequest req) {
      return new BrowserHandle() {
        @Override public String currentUrl() { return "https://app.example.com/chat"; }
        @Override public Object evaluate(String script) { scripts.add(script); return evalResult; }
        @Override public void installRecorder(String js) {}
        @Override public String storageState() { return "{\"cookies\":[]}"; }
        @Override public String identity() { return ""; }
        @Override public void close() {}
        @Override public void navigate(String url) { navigated.add(url); }
      };
    }
  }

  private static ObjectNode connection(String baseUrl, String chatPath) {
    return JSON.createObjectNode()
        .put("provider", "custom").put("name", "App")
        .put("baseUrl", baseUrl).put("chatPath", chatPath)
        .put("aiMethod", "POST").put("aiResponsePointer", "/answer")
        .put("replayMode", "browser");
  }

  @Test
  void relativeChatPathIsResolvedAgainstBaseUrlAndPageNavigatesFirst() {
    var launcher = new RecordingLauncher();
    var adapter = new BrowserReplayAdapter(launcher);
    var request = new ChatRequest(connection("https://app.example.com", "/v1/chat"),
        "hello", List.of(), JSON.createObjectNode(), "owner-1", "alice", () -> false);
    var events = adapter.stream(request).collectList().block();
    assertNotNull(events);
    assertEquals(List.of("https://app.example.com"), launcher.navigated);
    assertEquals(1, launcher.scripts.size());
    String script = launcher.scripts.get(0);
    assertTrue(script.contains("https://app.example.com/v1/chat"),
        "fetch must use the resolved absolute URL, was: " + script);
    assertFalse(script.contains("fetch(\"/v1/chat\""),
        "fetch must not use the bare relative path: " + script);
    assertEquals(1, events.size());
    assertEquals("delta", events.get(0).type());
    assertEquals("hello", events.get(0).data().path("text").asText());
  }

  @Test
  void absoluteChatPathIsUsedAsIs() {
    var launcher = new RecordingLauncher();
    var adapter = new BrowserReplayAdapter(launcher);
    var request = new ChatRequest(
        connection("https://app.example.com", "https://api.other.com/v9/ask"),
        "hello", List.of(), JSON.createObjectNode(), "owner-1", "alice", () -> false);
    adapter.stream(request).collectList().block();
    assertTrue(launcher.scripts.get(0).contains("https://api.other.com/v9/ask"));
  }

  @Test
  void relativeChatPathWithoutBaseUrlFailsClearly() {
    var adapter = new BrowserReplayAdapter(new RecordingLauncher());
    var request = new ChatRequest(connection("", "/v1/chat"),
        "hello", List.of(), JSON.createObjectNode(), "owner-1", "alice", () -> false);
    // The stream fails with a clear error instead of fetching against about:blank.
    var error = assertThrows(IllegalArgumentException.class,
        () -> adapter.stream(request).collectList().block());
    assertTrue(error.getMessage().contains("baseUrl"));
  }

  @Test
  void resolveUrlCases() {
    assertEquals("https://app.example.com/v1/chat",
        BrowserReplayAdapter.resolveUrl("https://app.example.com", "/v1/chat"));
    assertEquals("https://app.example.com/v1/chat",
        BrowserReplayAdapter.resolveUrl("https://app.example.com/", "/v1/chat"));
    assertEquals("https://api.other.com/v9/ask",
        BrowserReplayAdapter.resolveUrl("https://app.example.com", "https://api.other.com/v9/ask"));
    assertEquals("", BrowserReplayAdapter.resolveUrl("https://app.example.com", ""));
  }
}
