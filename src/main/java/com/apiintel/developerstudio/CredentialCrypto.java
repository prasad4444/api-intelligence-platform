package com.apiintel.developerstudio;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * AES-256-GCM encryption for Developer Studio connector credentials.
 *
 * <p>Credentials are stored only as encrypted fields in the MongoDB
 * {@code ds_connections} collection. The master key comes from the
 * {@code developer-studio.encryption-key} property or the
 * {@code DEVELOPER_STUDIO_ENCRYPTION_KEY} environment variable and must be a
 * Base64-encoded 32-byte key (generate one with
 * {@code openssl rand -base64 32}).</p>
 *
 * <p>Fail closed: when the key is missing or invalid, encrypting (and therefore
 * saving a credential) throws {@link IllegalStateException} and nothing is
 * stored. Plaintext secrets and key material are never logged, returned in
 * error messages, or written to audit records.</p>
 *
 * <p>Each credential gets a fresh random salt and IV. A per-credential key is
 * derived from the master key with HKDF-SHA256 (salt as the HKDF salt), then
 * the secret is encrypted with AES-256-GCM; the GCM authentication tag is
 * appended to the ciphertext by the JCE provider.</p>
 */
@Component
public class CredentialCrypto {

    public static final String ALGORITHM = "AES-256-GCM";
    public static final int KEY_VERSION = 1;

    private static final int KEY_BYTES = 32;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final byte[] HKDF_INFO =
            "developer-studio-credential".getBytes(StandardCharsets.UTF_8);

    private final String configuredKey;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public CredentialCrypto(
            @Value("${developer-studio.encryption-key:${DEVELOPER_STUDIO_ENCRYPTION_KEY:}}")
            String configuredKey) {
        this.configuredKey = configuredKey;
    }

    /** Encrypted credential fields as stored in MongoDB; no plaintext. */
    public record Encrypted(String ciphertext, String iv, String salt,
                            String algorithm, int keyVersion) {
    }

    /** True when a syntactically valid 32-byte Base64 key is configured. */
    public boolean isConfigured() {
        try {
            masterKey();
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /**
     * Encrypt a secret for storage.
     *
     * @throws IllegalStateException if the encryption key is missing/invalid
     *                               (fail closed; nothing must be stored)
     */
    public Encrypted encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            throw new IllegalArgumentException("secret is required");
        }
        byte[] master = masterKey();
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(salt);
        random.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(deriveKey(master, salt), "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new Encrypted(
                    Base64.getEncoder().encodeToString(ciphertext),
                    Base64.getEncoder().encodeToString(iv),
                    Base64.getEncoder().encodeToString(salt),
                    ALGORITHM, KEY_VERSION);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("credential encryption failed", e);
        } finally {
            Arrays.fill(master, (byte) 0);
        }
    }

    /**
     * Decrypt stored credential fields. Internal use only: callers must never
     * return, log, or audit the plaintext.
     *
     * @throws IllegalStateException if the key is missing/invalid or the
     *                               ciphertext does not authenticate
     */
    public String decrypt(Encrypted encrypted) {
        if (encrypted == null) {
            throw new IllegalArgumentException("encrypted credential is required");
        }
        return decrypt(encrypted.ciphertext(), encrypted.iv(), encrypted.salt());
    }

    /** See {@link #decrypt(Encrypted)}. */
    public String decrypt(String ciphertext, String iv, String salt) {
        byte[] master = masterKey();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(deriveKey(master,
                            Base64.getDecoder().decode(salt)), "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS,
                            Base64.getDecoder().decode(iv)));
            byte[] plaintext = cipher.doFinal(Base64.getDecoder().decode(ciphertext));
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException(
                    "credential decryption failed; the stored credential or "
                            + "encryption key may have changed", e);
        } finally {
            Arrays.fill(master, (byte) 0);
        }
    }

    /** Generate a fresh Base64-encoded 32-byte key for configuration. */
    public static String generateKeyBase64() {
        byte[] key = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    private byte[] masterKey() {
        if (configuredKey == null || configuredKey.isBlank()) {
            throw new IllegalStateException(
                    "developer-studio.encryption-key / "
                            + "DEVELOPER_STUDIO_ENCRYPTION_KEY is not configured; "
                            + "refusing to store credentials without encryption");
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(configuredKey.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "developer-studio.encryption-key must be a Base64-encoded "
                            + "32-byte key", e);
        }
        if (key.length != KEY_BYTES) {
            Arrays.fill(key, (byte) 0);
            throw new IllegalStateException(
                    "developer-studio.encryption-key must decode to exactly "
                            + "32 bytes for AES-256");
        }
        return key;
    }

    /** HKDF-SHA256 (RFC 5869) deriving a 32-byte per-credential key. */
    private static byte[] deriveKey(byte[] masterKey, byte[] salt)
            throws GeneralSecurityException {
        Mac hmac = Mac.getInstance("HmacSHA256");
        // Extract: PRK = HMAC(salt, masterKey)
        hmac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = hmac.doFinal(masterKey);
        try {
            // Expand: T(1) = HMAC(PRK, info || 0x01); 32 bytes is one block.
            hmac.init(new SecretKeySpec(prk, "HmacSHA256"));
            hmac.update(HKDF_INFO);
            return hmac.doFinal(new byte[]{0x01});
        } finally {
            Arrays.fill(prk, (byte) 0);
        }
    }
}
