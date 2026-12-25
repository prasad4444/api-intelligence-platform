package com.apiintel.platform;
import static org.junit.jupiter.api.Assertions.*;
import com.apiintel.platform.connectors.*; import com.apiintel.platform.connectors.ConnectorTypes.*;
import com.apiintel.platform.security.PlatformAccess; import com.apiintel.platform.vault.AesGcmCipher;
import java.util.*; import org.junit.jupiter.api.Test;
class EnterprisePhase1Test {
  static PlatformConnector fake(String id){ return new PlatformConnector(){
    public Metadata metadata(){ return new Metadata(id,id,"test",SupportLevel.CONFIGURABLE_API,Mechanism.HTTP_API,Set.of(Capability.READ)); } }; }
  @Test void registryCatalogAndUnknown(){
    var r=new ConnectorRegistry(List.of(fake("b"),fake("a")));
    assertEquals(List.of("a","b"),r.catalog().stream().map(Metadata::id).toList());
    assertFalse(r.execute("missing",new Request("read",Map.of()),new Context("u","w",Map.of())).success());
    assertThrows(IllegalStateException.class,()->new ConnectorRegistry(List.of(fake("a"),fake("a"))));
  }
  @Test void vaultRoundTripTamperAndMask(){
    String key=Base64.getEncoder().encodeToString(new byte[32]);
    var c=new AesGcmCipher(key); String enc=c.encrypt("secret-token");
    assertTrue(enc.startsWith("v1:")); assertFalse(enc.contains("secret-token"));
    assertEquals("secret-token",c.decrypt(enc));
    assertThrows(RuntimeException.class,()->c.decrypt(enc+"x"));
    assertThrows(IllegalArgumentException.class,()->new AesGcmCipher("aGk="));
    assertEquals("••••••••",AesGcmCipher.mask("x"));
  }
  @Test void rbacLeastPrivilege(){
    assertTrue(PlatformAccess.allowed(List.of(PlatformAccess.Role.DEVELOPER),PlatformAccess.Permission.TEST_EXECUTE));
    assertFalse(PlatformAccess.allowed(List.of(PlatformAccess.Role.DEVELOPER),PlatformAccess.Permission.ADMIN_VAULT));
    assertFalse(PlatformAccess.allowed(List.of(PlatformAccess.Role.VIEWER),PlatformAccess.Permission.CONNECTOR_EXECUTE));
    assertTrue(PlatformAccess.allowed(List.of(PlatformAccess.Role.SUPER_ADMIN),PlatformAccess.Permission.ADMIN_VAULT));
  }
}
