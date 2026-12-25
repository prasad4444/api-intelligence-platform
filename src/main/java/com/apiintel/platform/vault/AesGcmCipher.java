package com.apiintel.platform.vault;
import java.nio.charset.StandardCharsets; import java.security.SecureRandom; import java.util.Base64;
import javax.crypto.Cipher; import javax.crypto.spec.GCMParameterSpec; import javax.crypto.spec.SecretKeySpec;
/** AES-256-GCM field encryption. Key: base64 32 bytes from PLATFORM_VAULT_KEY (deployment secret, never stored in DB/Git).
 * Format v1:<base64 nonce>:<base64 ciphertext>. Existing com.apiintel.security.Vault remains authoritative until migrated. */
public final class AesGcmCipher {
  private final SecretKeySpec key; private final SecureRandom random=new SecureRandom();
  public AesGcmCipher(String base64Key){
    byte[] raw=Base64.getDecoder().decode(base64Key==null?"":base64Key);
    if(raw.length!=32) throw new IllegalArgumentException("PLATFORM_VAULT_KEY must decode to 32 bytes");
    key=new SecretKeySpec(raw,"AES");
  }
  public String encrypt(String plaintext){
    try{ byte[] nonce=new byte[12]; random.nextBytes(nonce);
      Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(128,nonce));
      byte[] ct=c.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
      return "v1:"+Base64.getEncoder().encodeToString(nonce)+":"+Base64.getEncoder().encodeToString(ct);
    }catch(Exception e){ throw new IllegalStateException("encryption failed",e); }
  }
  public String decrypt(String encoded){
    try{ String[] p=encoded.split(":",3);
      if(p.length!=3||!"v1".equals(p[0])) throw new IllegalArgumentException("unsupported vault format");
      Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,Base64.getDecoder().decode(p[1])));
      return new String(c.doFinal(Base64.getDecoder().decode(p[2])),StandardCharsets.UTF_8);
    }catch(IllegalArgumentException e){ throw e; }
     catch(Exception e){ throw new IllegalStateException("decryption failed",e); }
  }
  public static String mask(String secret){ return secret==null||secret.isBlank()?"":"••••••••"; }
}
