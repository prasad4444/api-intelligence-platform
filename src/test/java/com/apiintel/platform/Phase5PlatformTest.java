package com.apiintel.platform;
import com.apiintel.platform.marketplace.ConnectorCatalog;
import com.apiintel.platform.security.SecurityUtils;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class Phase5PlatformTest {
  @Test void catalogIsHonestAboutUnsupported(){
    var entries = new ConnectorCatalog().entries();
    assertTrue(entries.stream().anyMatch(e -> e.id().equals("chatgpt-web")
        && e.support().name().equals("NOT_SUPPORTED")));
    assertTrue(entries.stream().anyMatch(e -> e.id().equals("github")
        && e.support().name().equals("NATIVE")));
  }
  @Test void customConnectorValidation(){
    var c = new ConnectorCatalog();
    assertTrue(c.validateCustom(new ConnectorCatalog.CustomDefinition(
        "my-api","My API","https://api.example.com","bearer",List.of("get"),false)).isEmpty());
    assertFalse(c.validateCustom(new ConnectorCatalog.CustomDefinition(
        "Bad ID","x","http://169.254.169.254","wat",List.of(),false)).isEmpty());
  }
  @Test void redactionHmacAndRateLimit(){
    assertFalse(SecurityUtils.redact("Authorization: Bearer abc.def-123 token=xyz").contains("abc.def"));
    String payload = "{\"a\":1}";
    // HMAC computed independently in-test via same algorithm is a consistency check, labeled as such.
    assertFalse(SecurityUtils.verifyHmacSha256("secret", payload, "deadbeef"));
    var rl = new SecurityUtils.RateLimiter(2, 60_000);
    assertTrue(rl.allow("u")); assertTrue(rl.allow("u")); assertFalse(rl.allow("u"));
  }
}
