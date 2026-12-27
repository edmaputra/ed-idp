package io.github.edmaputra.edidp.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link AesGcmPrivateKeyCipher}.
 *
 * @author edmaputra
 * @since 0.0.1
 */
class AesGcmPrivateKeyCipherTests {

  private static final String ENCRYPTION_KEY = "test-encryption-secret";

  private static final String PLAINTEXT = "{\"kty\":\"RSA\",\"kid\":\"kid-1\",\"d\":\"private-exponent\"}";

  private static final SigningKeyProperties PROPERTIES = properties(ENCRYPTION_KEY);

  @Test
  void encryptThenDecryptRoundTripsPlaintext() {
    AesGcmPrivateKeyCipher cipher = new AesGcmPrivateKeyCipher(PROPERTIES);

    String encrypted = cipher.encrypt(PLAINTEXT);

    assertThat(cipher.decrypt(encrypted)).isEqualTo(PLAINTEXT);
  }

  @Test
  void encryptUsesFreshRandomIvSoCiphertextsDiffer() {
    AesGcmPrivateKeyCipher cipher = new AesGcmPrivateKeyCipher(PROPERTIES);

    String first = cipher.encrypt(PLAINTEXT);
    String second = cipher.encrypt(PLAINTEXT);

    assertThat(first).isNotEqualTo(second);
    assertThat(cipher.decrypt(first)).isEqualTo(PLAINTEXT);
    assertThat(cipher.decrypt(second)).isEqualTo(PLAINTEXT);
  }

  @Test
  void encryptOutputIsVersionedAndDoesNotExposePlaintext() {
    AesGcmPrivateKeyCipher cipher = new AesGcmPrivateKeyCipher(PROPERTIES);

    String encrypted = cipher.encrypt(PLAINTEXT);

    assertThat(encrypted).startsWith("v1:");
    assertThat(encrypted).doesNotContain(PLAINTEXT);
    assertThat(encrypted).doesNotContain("private-exponent");
  }

  @Test
  void decryptWithDifferentKeyFails() {
    AesGcmPrivateKeyCipher encryptingCipher = new AesGcmPrivateKeyCipher(PROPERTIES);
    AesGcmPrivateKeyCipher wrongKeyCipher =
        new AesGcmPrivateKeyCipher(properties("different-encryption-secret"));
    String encrypted = encryptingCipher.encrypt(PLAINTEXT);

    assertThatThrownBy(() -> wrongKeyCipher.decrypt(encrypted))
        .isInstanceOf(PrivateKeyCipherException.class);
  }

  @Test
  void decryptWithTamperedPayloadFails() {
    AesGcmPrivateKeyCipher cipher = new AesGcmPrivateKeyCipher(PROPERTIES);
    String encrypted = cipher.encrypt(PLAINTEXT);
    int tamperIndex = "v1:".length() + 8;
    char originalChar = encrypted.charAt(tamperIndex);
    char replacementChar = originalChar == 'A' ? 'B' : 'A';
    String tampered = encrypted.substring(0, tamperIndex)
        + replacementChar
        + encrypted.substring(tamperIndex + 1);

    assertThatThrownBy(() -> cipher.decrypt(tampered))
        .isInstanceOf(PrivateKeyCipherException.class);
  }

  @Test
  void decryptRejectsUnsupportedPrefix() {
    AesGcmPrivateKeyCipher cipher = new AesGcmPrivateKeyCipher(PROPERTIES);

    assertThatThrownBy(() -> cipher.decrypt("v2:abc"))
        .isInstanceOf(PrivateKeyCipherException.class);
  }

  @Test
  void decryptRejectsMalformedBase64() {
    AesGcmPrivateKeyCipher cipher = new AesGcmPrivateKeyCipher(PROPERTIES);

    assertThatThrownBy(() -> cipher.decrypt("v1:not-valid-base64!!!"))
        .isInstanceOf(PrivateKeyCipherException.class);
  }

  @Test
  void decryptRejectsTruncatedPayload() {
    AesGcmPrivateKeyCipher cipher = new AesGcmPrivateKeyCipher(PROPERTIES);

    assertThatThrownBy(() -> cipher.decrypt("v1:AAAA"))
        .isInstanceOf(PrivateKeyCipherException.class);
  }

  private static SigningKeyProperties properties(String encryptionKey) {
    return new SigningKeyProperties(
        Duration.ofDays(30),
        Duration.ofDays(7),
        "RS256",
        encryptionKey);
  }
}
