package com.apiintel.platform.connectors;
import com.apiintel.platform.connectors.ConnectorTypes.*;
import java.util.*;
import org.springframework.stereotype.Component;
/**
 * Real HTTP adapters. Credentials come from Context.config (supplied from the encrypted vault by the
 * caller); they are never stored or logged here. Unconfigured connectors report unhealthy honestly.
 * Live verification requires user credentials — unit tests use a fake transport (mocked).
 */
abstract class BaseHttpConnector implements PlatformConnector {
  protected final HttpJsonClient http;
  BaseHttpConnector(HttpJsonClient http){ this.http = http; }
  protected boolean allowPrivate(Context c){ return Boolean.parseBoolean(c.config().getOrDefault("allowPrivate","false")); }
  protected Result call(Context c, String method, String url, Map<String,String> headers, String body){
    try {
      SsrfGuard.validate(url, allowPrivate(c));
      HttpJsonClient.Response r = http.request(method, url, headers, body);
      boolean ok = r.status() >= 200 && r.status() < 300;
      return new Result(ok, "HTTP " + r.status(), r.body());
    } catch (Exception e) { return new Result(false, e.getMessage(), null); }
  }
  protected static String req(Context c, String key){
    String v = c.config().get(key);
    if (v == null || v.isBlank()) throw new IllegalArgumentException("connector not configured: missing " + key);
    return v;
  }
  protected static String trimSlash(String s){ return s.endsWith("/") ? s.substring(0, s.length()-1) : s; }
  protected static String esc(String s){ return s.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n"); }
  public Health testConnection(Context c){
    Result r = execute(new Request("health", Map.of()), c);
    return new Health(r.success(), r.detail());
  }
}
