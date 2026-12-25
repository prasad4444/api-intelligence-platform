package com.apiintel.platform.security;
import java.nio.charset.StandardCharsets; import java.security.*; import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac; import javax.crypto.spec.SecretKeySpec;
/** Security hardening utilities (section 19): secret redaction, webhook HMAC, rate limiting. */
public final class SecurityUtils {
  private SecurityUtils(){}
  public static String redact(String text){
    if (text==null) return null;
    return text.replaceAll("(?i)(bearer\\s+)[A-Za-z0-9._\\-]+","$1••••")
        .replaceAll("(?i)((?:api[_-]?key|token|password|secret)\\s*[:=]\\s*)\\S+","$1••••")
        .replaceAll("sk-[A-Za-z0-9]{16,}","sk-••••")
        .replaceAll("gh[pousr]_[A-Za-z0-9]{16,}","gh_••••");
  }
  public static boolean verifyHmacSha256(String secret, String payload, String expectedHex){
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      String actual = HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
      return MessageDigest.isEqual(actual.getBytes(StandardCharsets.UTF_8),
          (expectedHex==null?"":expectedHex.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
    } catch (Exception e){ return false; }
  }
  /** Fixed-window per-key rate limiter. */
  public static final class RateLimiter {
    private final int limit; private final long windowMs;
    private final Map<String,long[]> state = new ConcurrentHashMap<>();
    public RateLimiter(int limit, long windowMs){ this.limit=limit; this.windowMs=windowMs; }
    public synchronized boolean allow(String key){
      long now = System.currentTimeMillis();
      long[] s = state.computeIfAbsent(key, k -> new long[]{now,0});
      if (now - s[0] >= windowMs){ s[0]=now; s[1]=0; }
      return ++s[1] <= limit;
    }
  }
}
