package com.apiintel.notify;

import com.apiintel.security.Vault;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Sends mail through the owner's PERSONAL Outlook account via Microsoft Graph
 * delegated Mail.Send (POST /me/sendMail). No SMTP, no password auth.
 *
 * <p>Config comes only from env (see platform.outlook.* in application.yml):
 * OUTLOOK_CLIENT_ID, OUTLOOK_CLIENT_SECRET, OUTLOOK_REFRESH_TOKEN. The
 * refresh token is exchanged for a short-lived access token at the Microsoft
 * identity token endpoint; when the exchange returns a rotated refresh token
 * it is persisted to the Vault under {@code outlook-refresh-token} and the
 * vault value is preferred on later sends, so a rotation survives restarts.
 * The bootstrap env value is only the starting point.
 *
 * <p>If Graph is not configured, {@link #sendPinEmail} returns false and the
 * caller must still answer generically — a missing mail setup must never leak
 * to a password-reset caller.
 */
@Service
public class OutlookGraphMailService {

  private static final Logger log = LoggerFactory.getLogger(OutlookGraphMailService.class);
  public static final String VAULT_REFRESH_TOKEN_NAME = "outlook-refresh-token";
  private static final String GRAPH_SCOPE = "https://graph.microsoft.com/Mail.Send offline_access";
  private static final String DEFAULT_TOKEN_URL =
      "https://login.microsoftonline.com/common/oauth2/v2.0/token";
  private static final String DEFAULT_SEND_MAIL_URL =
      "https://graph.microsoft.com/v1.0/me/sendMail";

  private final String clientId;
  private final String clientSecret;
  private final String envRefreshToken;
  private final Vault vault;
  private final String tokenUrl;
  private final String sendMailUrl;
  private final HttpClient http = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(15)).build();
  private final ObjectMapper json = new ObjectMapper();

  @Autowired
  public OutlookGraphMailService(
      @Value("${platform.outlook.client-id:}") String clientId,
      @Value("${platform.outlook.client-secret:}") String clientSecret,
      @Value("${platform.outlook.refresh-token:}") String envRefreshToken,
      Vault vault) {
    this(clientId, clientSecret, envRefreshToken, vault, DEFAULT_TOKEN_URL, DEFAULT_SEND_MAIL_URL);
  }

  /** Test seam: same service with overridable Graph endpoints (e.g. WireMock). */
  OutlookGraphMailService(String clientId, String clientSecret, String envRefreshToken,
      Vault vault, String tokenUrl, String sendMailUrl) {
    this.clientId = clientId == null ? "" : clientId;
    this.clientSecret = clientSecret == null ? "" : clientSecret;
    this.envRefreshToken = envRefreshToken == null ? "" : envRefreshToken;
    this.vault = vault;
    this.tokenUrl = tokenUrl;
    this.sendMailUrl = sendMailUrl;
  }

  /** True when a Graph send can be attempted (client + secret + a refresh token). */
  public boolean configured() {
    return !clientId.isBlank() && !clientSecret.isBlank() && !effectiveRefreshToken().isBlank();
  }

  /**
   * Sends the reset PIN as plain text (PIN + expiry, no links). Returns false
   * — never throws — when Graph is unconfigured or the send fails, so the
   * reset endpoint can stay generic. Details go only to the server log.
   */
  public boolean sendPinEmail(String to, String pin, int expiryMinutes) {
    String subject = "Your Developer Platform password reset PIN";
    String body = "Your password reset PIN is: " + pin + "\n\n"
        + "It expires in " + expiryMinutes + " minutes and can be used once. "
        + "If you did not request a password reset, ignore this email — "
        + "your password has not changed.";
    return sendMail(to, subject, body);
  }

  /** Plain-text Graph send. Returns false on any failure; never throws. */
  public boolean sendMail(String to, String subject, String body) {
    if (to == null || to.isBlank() || subject == null || body == null) return false;
    if (!configured()) {
      log.warn("Outlook Graph mail is not configured; skipping mail to {}", redact(to));
      return false;
    }
    try {
      String refreshToken = effectiveRefreshToken();
      String accessToken = exchangeForAccessToken(refreshToken);
      if (accessToken == null || accessToken.isBlank()) {
        log.warn("Outlook Graph token exchange failed; skipping mail to {}", redact(to));
        return false;
      }
      ObjectNode message = json.createObjectNode();
      message.put("subject", subject);
      ObjectNode textBody = message.putObject("body");
      textBody.put("contentType", "Text");
      textBody.put("content", body);
      var recipient = message.putArray("toRecipients").addObject();
      recipient.putObject("emailAddress").put("address", to);
      ObjectNode payload = json.createObjectNode();
      payload.set("message", message);
      payload.put("saveToSentItems", "true");
      HttpRequest req = HttpRequest.newBuilder(URI.create(sendMailUrl))
          .timeout(Duration.ofSeconds(15))
          .header("Authorization", "Bearer " + accessToken)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
          .build();
      HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
      if (res.statusCode() == 202) return true;
      log.warn("Outlook Graph sendMail rejected mail to {}: HTTP {}",
          redact(to), res.statusCode());
      return false;
    } catch (Exception e) {
      log.warn("Outlook Graph mail to {} failed: {}", redact(to), e.getMessage());
      return false;
    }
  }

  /**
   * Refresh-token grant. Returns the access token, or null on failure. A
   * rotated refresh token in the response is persisted to the Vault so the
   * next send (and the next restart) uses it.
   */
  private String exchangeForAccessToken(String refreshToken) throws Exception {
    String form = "grant_type=refresh_token"
        + "&client_id=" + encode(clientId)
        + "&client_secret=" + encode(clientSecret)
        + "&refresh_token=" + encode(refreshToken)
        + "&scope=" + encode(GRAPH_SCOPE);
    HttpRequest req = HttpRequest.newBuilder(URI.create(tokenUrl))
        .timeout(Duration.ofSeconds(15))
        .header("Content-Type", "application/x-www-form-urlencoded")
        .POST(HttpRequest.BodyPublishers.ofString(form))
        .build();
    HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
    if (res.statusCode() != 200) {
      log.warn("Outlook Graph token endpoint returned HTTP {}", res.statusCode());
      return null;
    }
    var node = json.readTree(res.body());
    String rotated = node.path("refresh_token").asText("");
    if (!rotated.isBlank() && !rotated.equals(refreshToken)) persistRefreshToken(rotated);
    return node.path("access_token").asText("");
  }

  /** Vault value wins over the bootstrap env value; "" when neither exists. */
  private String effectiveRefreshToken() {
    if (vault != null) {
      try {
        String stored = vault.get(VAULT_REFRESH_TOKEN_NAME);
        if (stored != null && !stored.isBlank()) return stored;
      } catch (Exception e) {
        log.warn("Could not read rotated Outlook refresh token from vault: {}", e.getMessage());
      }
    }
    return envRefreshToken;
  }

  private void persistRefreshToken(String rotated) {
    if (vault == null) return;
    try {
      vault.put(VAULT_REFRESH_TOKEN_NAME, rotated);
    } catch (Exception e) {
      log.warn("Could not persist rotated Outlook refresh token to vault: {}", e.getMessage());
    }
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  /** Never log a full address; the domain is enough to diagnose routing. */
  private static String redact(String to) {
    int at = to.indexOf('@');
    return at < 0 ? "?" : "***@" + to.substring(at + 1);
  }
}
