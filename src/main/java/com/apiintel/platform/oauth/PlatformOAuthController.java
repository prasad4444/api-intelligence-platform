package com.apiintel.platform.oauth;
import com.apiintel.platform.audit.AuditLog;
import com.apiintel.platform.connectors.HttpJsonClient;
import com.apiintel.platform.connectors.SsrfGuard;
import com.apiintel.platform.security.*;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
/**
 * OAuth 2.0 authorization-code + PKCE scaffolding for connectors (section 4/5).
 * Provider endpoints/client id are admin-configured per request (from UI/vault); nothing is hardcoded
 * to a provider and no token is stored here — the token response is returned once to the authorized
 * caller, who must persist it only as vault ciphertext. State is single-use, 10-minute TTL, bound to user.
 * Live verification requires a real provider app; unit tests cover PKCE/state/URL building with fake transport.
 */
@RestController @RequestMapping("/api/platform/oauth")
public class PlatformOAuthController {
  public record StartBody(String provider, String authorizationUrl, String tokenUrl, String clientId,
                          String redirectUri, String scope, boolean allowPrivate) {}
  public record CallbackBody(String state, String code, String clientSecret) {}
  record Pending(String user, StartBody cfg, String verifier, Instant expires) {}
  private final Map<String,Pending> pending = new ConcurrentHashMap<>();
  private final HttpJsonClient http; private final PermissionGuard guard; private final AuditLog audit;
  public PlatformOAuthController(HttpJsonClient h, PermissionGuard g, AuditLog a){ http=h; guard=g; audit=a; }

  static String b64(byte[] b){ return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
  static String challenge(String verifier) throws Exception {
    return b64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
  }
  static String random(int bytes){ byte[] b=new byte[bytes]; new SecureRandom().nextBytes(b); return b64(b); }

  @PostMapping("/start")
  public Map<String,Object> start(@RequestBody StartBody cfg, Authentication auth) throws Exception {
    guard.require(auth, PlatformAccess.Permission.CONNECTOR_MANAGE);
    SsrfGuard.validate(cfg.authorizationUrl(), cfg.allowPrivate());
    SsrfGuard.validate(cfg.tokenUrl(), cfg.allowPrivate());
    if (cfg.clientId()==null||cfg.clientId().isBlank()||cfg.redirectUri()==null||cfg.redirectUri().isBlank())
      throw new IllegalArgumentException("clientId and redirectUri required");
    String state = random(24), verifier = random(48);
    pending.put(state, new Pending(auth.getName(), cfg, verifier, Instant.now().plusSeconds(600)));
    String url = cfg.authorizationUrl() + (cfg.authorizationUrl().contains("?")?"&":"?")
      + "response_type=code&client_id="+enc(cfg.clientId())+"&redirect_uri="+enc(cfg.redirectUri())
      + "&state="+enc(state)+"&code_challenge="+challenge(verifier)+"&code_challenge_method=S256"
      + (cfg.scope()==null||cfg.scope().isBlank()?"":"&scope="+enc(cfg.scope()));
    audit.record(auth.getName(),"oauth.start",cfg.provider(),"STARTED");
    return Map.of("authorizationUrl",url,"state",state,"expiresInSeconds",600);
  }

  @PostMapping("/callback")
  public Map<String,Object> callback(@RequestBody CallbackBody body, Authentication auth) throws Exception {
    guard.require(auth, PlatformAccess.Permission.CONNECTOR_MANAGE);
    Pending p = pending.remove(body.state()); // single-use even on failure
    if (p==null || p.expires().isBefore(Instant.now()) || !p.user().equals(auth.getName()))
      throw new IllegalArgumentException("invalid or expired oauth state");
    String form = "grant_type=authorization_code&code="+enc(body.code())
      +"&redirect_uri="+enc(p.cfg().redirectUri())+"&client_id="+enc(p.cfg().clientId())
      +"&code_verifier="+enc(p.verifier())
      +(body.clientSecret()==null||body.clientSecret().isBlank()?"":"&client_secret="+enc(body.clientSecret()));
    HttpJsonClient.Response r = http.request("POST", p.cfg().tokenUrl(),
        Map.of("Content-Type","application/x-www-form-urlencoded","Accept","application/json"), form);
    boolean ok = r.status()>=200 && r.status()<300;
    audit.record(auth.getName(),"oauth.callback",p.cfg().provider(),ok?"TOKEN_RECEIVED":"FAILED_"+r.status());
    // Token body returned once to authorized caller for vault-ciphertext storage; never logged/audited.
    return Map.of("success",ok,"status",r.status(),"tokenResponse",ok?r.body():"");
  }
  private static String enc(String s){ return URLEncoder.encode(s,StandardCharsets.UTF_8); }
}
