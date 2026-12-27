package io.github.edmaputra.edidp.keys;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM {@link PrivateKeyCipher} deriving its encryption key from the configured secret.
 *
 * <p>Payload format: {@code v1:} followed by Base64 of the 12-byte random IV concatenated with
 * the authenticated ciphertext. Plaintext and key material are never logged.
 *
 * @author edmaputra
 * @since 0.0.1
 */
public class AesGcmPrivateKeyCipher implements PrivateKeyCipher {

  private static final String ALGORITHM = "AES";

  private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";

  private static final String PAYLOAD_PREFIX = "v1:";

  private static final int IV_LENGTH_BYTES = 12;

  private static final int GCM_TAG_LENGTH_BITS = 128;

  private static final int GCM_TAG_LENGTH_BYTES = GCM_TAG_LENGTH_BITS / 8;

  private final SecretKeySpec secretKey;

  private final SecureRandom secureRandom;

  public AesGcmPrivateKeyCipher(SigningKeyProperties properties) {
    Objects.requireNonNull(properties, "properties must not be null");
    this.secretKey = deriveKey(properties.encryptionKey());
    this.secureRandom = new SecureRandom();
  }

  @Override
  public String encrypt(String plaintext) {
    if (plaintext == null) {
      throw new IllegalArgumentException("plaintext must not be null");
    }
    byte[] iv = new byte[IV_LENGTH_BYTES];
    secureRandom.nextBytes(iv);
    try {
      Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
      cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
      byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
      byte[] payload = new byte[iv.length + ciphertext.length];
      System.arraycopy(iv, 0, payload, 0, iv.length);
      System.arraycopy(ciphertext, 0, payload, iv.length, ciphertext.length);
      return PAYLOAD_PREFIX + Base64.getEncoder().encodeToString(payload);
    } catch (GeneralSecurityException exception) {
      throw new PrivateKeyCipherException("Failed to encrypt private key material", exception);
    }
  }

  @Override
  public String decrypt(String encrypted) {
    byte[] payload = decodePayload(encrypted);
    byte[] iv = Arrays.copyOfRange(payload, 0, IV_LENGTH_BYTES);
    byte[] ciphertext = Arrays.copyOfRange(payload, IV_LENGTH_BYTES, payload.length);
    try {
      Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
      cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
      byte[] plaintext = cipher.doFinal(ciphertext);
      return new String(plaintext, StandardCharsets.UTF_8);
    } catch (GeneralSecurityException exception) {
      throw new PrivateKeyCipherException("Failed to decrypt private key material", exception);
    }
  }

  private static byte[] decodePayload(String encrypted) {
    if (encrypted == null || !encrypted.startsWith(PAYLOAD_PREFIX)) {
      throw new PrivateKeyCipherException("Unsupported encrypted payload format");
    }
    byte[] payload;
    try {
      payload = Base64.getDecoder().decode(encrypted.substring(PAYLOAD_PREFIX.length()));
    } catch (IllegalArgumentException exception) {
      throw new PrivateKeyCipherException("Malformed encrypted payload", exception);
    }
    if (payload.length < IV_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES) {
      throw new PrivateKeyCipherException("Encrypted payload is truncated");
    }
    return payload;
  }

  private static SecretKeySpec deriveKey(String encryptionKey) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] keyBytes = digest.digest(encryptionKey.getBytes(StandardCharsets.UTF_8));
      return new SecretKeySpec(keyBytes, ALGORITHM);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 digest is not available", exception);
    }
  }
}
