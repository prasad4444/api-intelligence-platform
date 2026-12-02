package com.apiintel.chat;

import com.apiintel.studio.BrowserLauncher;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * Executes a captured chat request inside the provider's real web app using
 * the persistent per-connection browser profile (page.evaluate(fetch)). Used
 * when the captured protocol is device/session-bound (replayMode=browser).
 *
 * <p>D6: the adapter used to fetch the inferred (relative) {@code chatPath}
 * on a fresh blank page — {@code PlaywrightBrowserLauncher.open()} returns
 * a page at {@code about:blank} — so {@code fetch('/v1/chat')} resolved
 * against {@code about:blank} and failed. Only an absolute
 * {@code chatPath} could ever have worked. The page is now navigated to
 * the connection's {@code baseUrl} first, and {@code chatPath} is resolved
 * against that base URL, so the fetch always targets the provider origin
 * with the profile's session cookies. Launchers that do not implement the
 * typed {@code navigate()} (older fakes) fall back to fetching the
 * resolved absolute URL without navigating.
 */
@Component
public class BrowserReplayAdapter implements ChatAdapter {

  private final BrowserLauncher launcher;

  public BrowserReplayAdapter(BrowserLauncher launcher) {
    this.launcher = launcher;
  }

  @Override
  public String name() {
    return "browser-replay";
  }

  @Override
  public ObjectNode capabilities(ObjectNode connection) {
    return ChatSupport.capabilities("chat", false, false, true, true);
  }

  @Override
  public Flux<ChatEvent> stream(ChatRequest request) {
    return Flux.create(sink -> {
      try {
        var connection = request.connection();
        var body = connection.has("aiRequestTemplate")
          ? MultiStepAdapter.substitute(connection.path("aiRequestTemplate"),
              ChatSupport.JSON.createObjectNode().put("prompt", request.prompt()))
          : ChatSupport.JSON.createObjectNode().put("prompt", request.prompt());
        String chatPath = connection.path("chatPath").asText("");
        String baseUrl = connection.path("baseUrl").asText("");
        // D6: resolve the (usually relative) chatPath against the
        // connection's baseUrl, and navigate the replay page there first.
        String url = resolveUrl(baseUrl, chatPath);
        try (var handle = launcher.open(new BrowserLauncher.OpenRequest(
            connection, true, opened -> {}, capture -> {}, action -> {}, () -> request.cancelled().getAsBoolean()))) {
          if (!baseUrl.isBlank()) {
            try {
              handle.navigate(baseUrl);
            } catch (UnsupportedOperationException ignored) {
              // Launcher without typed navigation (e.g. an older fake):
              // the fetch below still uses the resolved absolute URL.
            }
          }
          var script = new StringBuilder();
          script.append("fetch(").append(ChatSupport.JSON.writeValueAsString(url)).append(",")
            .append("{method:").append(ChatSupport.JSON.writeValueAsString(connection.path("aiMethod").asText("POST")))
            .append(",headers:{'Content-Type':'application/json'},credentials:'include',body:")
            .append(ChatSupport.JSON.writeValueAsString(body.toString())).append("}")
            .append(".then(r=>r.text()).then(t=>t).catch(e=>String(e))");
          Object result = handle.evaluate(script.toString());
          String text = result == null ? "" : String.valueOf(result);
          if (text.isBlank() || text.toLowerCase(java.util.Locale.ROOT).contains("login")
              || text.toLowerCase(java.util.Locale.ROOT).contains("unauthorized")) {
            sink.error(new IllegalArgumentException("Browser session expired — reconnect required"));
            return;
          }
          var pointer = ChatSupport.pointer(connection.path("aiResponsePointer").asText());
          String delta;
          try {
            var parsed = ChatSupport.JSON.readTree(text);
            var selected = pointer.matches() ? parsed : parsed.at(pointer);
            delta = selected.isTextual() ? selected.asText() : selected.toString();
          } catch (Exception e) {
            delta = text;
          }
          if (!delta.isBlank()) sink.next(ChatSupport.delta(delta));
          sink.complete();
        }
      } catch (RuntimeException e) {
        sink.error(e);
      } catch (Exception e) {
        sink.error(new IllegalArgumentException("Browser replay failed: " + e.getMessage()));
      }
    });
  }

  /**
   * Resolves {@code chatPath} against the connection's base URL. An
   * absolute chatPath is used as-is; a relative one is resolved against
   * the base URL (so {@code /v1/chat} on {@code https://app.example.com}
   * becomes the absolute provider URL); with no base URL and a relative
   * path the old behaviour is kept and the caller fails with a clear
   * message instead of a blank-page fetch.
   */
  static String resolveUrl(String baseUrl, String chatPath) {
    if (chatPath == null || chatPath.isBlank()) return chatPath == null ? "" : chatPath;
    if (chatPath.startsWith("http://") || chatPath.startsWith("https://")) return chatPath;
    if (baseUrl == null || baseUrl.isBlank()) {
      throw new IllegalArgumentException(
          "Browser replay needs the connection baseUrl to resolve relative chatPath '" + chatPath + "'");
    }
    try {
      return URI.create(baseUrl).resolve(chatPath).toString();
    } catch (RuntimeException e) {
      throw new IllegalArgumentException(
          "Cannot resolve chatPath '" + chatPath + "' against baseUrl '" + baseUrl + "'", e);
    }
  }
}
