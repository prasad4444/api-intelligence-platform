package com.apiintel.chat;

import com.apiintel.integrations.AiChat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Normalized AI response model (prompt §18): every provider answer — template
 * HTTP, SSE, multi-step, browser replay, or a dedicated adapter — is reported
 * in the same shape so chat, investigations, and the future Engineering Brain
 * never have to know which provider produced the text.
 *
 * <p>Fields: provider, model (when available), conversation identifier,
 * request identifier, response text, markdown, structured output, citations,
 * attachments, streaming state, completion state, error classification,
 * duration, source metadata (template id, execution strategy, whether the
 * response came from a fixture).
 *
 * <p>Text extraction reuses the existing {@link AiChat#response} pointer
 * logic (JSON pointer, plus SSE event parsing when the connection declares
 * {@code aiResponseFormat=sse}), so a template's declared pointer is the
 * single source of truth for where the answer lives in a provider response.
 */
public final class NormalizedAiResponse {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final ObjectNode json;

  private NormalizedAiResponse(ObjectNode json) {
    this.json = json;
  }

  /**
   * Build a normalized response from a raw provider payload, extracting the
   * answer text through the connection's declared response pointer.
   *
   * @param connection the template-derived connection definition (carries
   *     {@code aiResponsePointer} / {@code aiResponseFormat})
   * @param provider provider key, e.g. {@code stylus}
   * @param model model name when known, or "" when the provider does not report one
   * @param conversationId conversation/session id when known, or ""
   * @param requestId request correlation id when known, or ""
   * @param raw the raw provider response JSON (or, for SSE, the raw event text)
   * @param durationMs wall-clock duration of the provider call
   * @param fixture true when {@code raw} is a test fixture rather than a live provider response
   */
  public static NormalizedAiResponse fromRaw(ObjectNode connection, String provider, String model,
                                             String conversationId, String requestId,
                                             JsonNode raw, long durationMs, boolean fixture) {
    JsonNode selected = AiChat.response(connection, raw);
    String text = selected.isTextual() ? selected.asText() : selected.toString();
    var out = JSON.createObjectNode();
    out.put("provider", provider == null ? "" : provider);
    out.put("model", model == null ? "" : model);
    out.put("conversationId", conversationId == null ? "" : conversationId);
    out.put("requestId", requestId == null ? "" : requestId);
    out.put("text", text);
    out.put("markdown", text);
    out.set("structuredOutput", selected.isObject() || selected.isArray() ? selected : JSON.createObjectNode());
    out.set("citations", JSON.createArrayNode());
    out.set("attachments", JSON.createArrayNode());
    out.put("streamingState", "DONE");
    out.put("completionState", "COMPLETED");
    out.put("errorClassification", "");
    out.put("durationMs", durationMs);
    var source = out.putObject("source");
    source.put("templateId", connection.path("templateId").asText(""));
    source.put("templateVersion", connection.path("templateVersion").asText(""));
    source.put("strategy", connection.path("replayMode").asText("").equals("browser") ? "BROWSER_UI" : "TEMPLATE_HTTP");
    source.put("fixture", fixture);
    source.put("responsePointer", connection.path("aiResponsePointer").asText(""));
    return new NormalizedAiResponse(out);
  }

  /** Normalized response for a failed call: no text, completion FAILED, error classified for the UI. */
  public static NormalizedAiResponse error(String provider, String model, String conversationId,
                                           String requestId, String errorClassification,
                                           String message, long durationMs) {
    var out = JSON.createObjectNode();
    out.put("provider", provider == null ? "" : provider);
    out.put("model", model == null ? "" : model);
    out.put("conversationId", conversationId == null ? "" : conversationId);
    out.put("requestId", requestId == null ? "" : requestId);
    out.put("text", "");
    out.put("markdown", "");
    out.set("structuredOutput", JSON.createObjectNode());
    out.set("citations", JSON.createArrayNode());
    out.set("attachments", JSON.createArrayNode());
    out.put("streamingState", "DONE");
    out.put("completionState", "FAILED");
    out.put("errorClassification", errorClassification == null || errorClassification.isBlank()
        ? "PROVIDER_ERROR" : errorClassification);
    out.put("errorMessage", message == null ? "" : message);
    out.put("durationMs", durationMs);
    out.putObject("source").put("fixture", false);
    return new NormalizedAiResponse(out);
  }

  public String text() {
    return json.path("text").asText("");
  }

  public String completionState() {
    return json.path("completionState").asText("");
  }

  public String errorClassification() {
    return json.path("errorClassification").asText("");
  }

  public ObjectNode toJson() {
    return json.deepCopy();
  }

  @Override
  public String toString() {
    return json.toString();
  }
}
