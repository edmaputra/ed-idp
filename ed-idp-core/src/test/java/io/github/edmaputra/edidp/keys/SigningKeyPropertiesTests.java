package io.github.edmaputra.edidp.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link SigningKeyProperties} defaults and validation.
 *
 * @author edmaputra
 * @since 0.0.1
 */
class SigningKeyPropertiesTests {

  @Test
  void validRs256PropertiesAreAccepted() {
    SigningKeyProperties properties = new SigningKeyProperties(
        Duration.ofDays(30),
        Duration.ofDays(7),
        "RS256",
        "test-encryption-secret");

    assertThat(properties.rotationInterval()).isEqualTo(Duration.ofDays(30));
    assertThat(properties.gracePeriod()).isEqualTo(Duration.ofDays(7));
    assertThat(properties.algorithm()).isEqualTo("RS256");
    assertThat(properties.encryptionKey()).isEqualTo("test-encryption-secret");
  }

  @Test
  void defaultsExposeDocumentedValues() {
    SigningKeyProperties properties = SigningKeyProperties.defaults();

    assertThat(properties.rotationInterval()).isEqualTo(Duration.ofDays(30));
    assertThat(properties.gracePeriod()).isEqualTo(Duration.ofDays(7));
    assertThat(properties.algorithm()).isEqualTo("RS256");
    assertThat(properties.encryptionKey()).isNotBlank();
  }

  @Test
  void algorithmIsTrimmedBeforeValidation() {
    SigningKeyProperties properties = new SigningKeyProperties(
        Duration.ofDays(30),
        Duration.ofDays(7),
        " RS256 ",
        "test-encryption-secret");

    assertThat(properties.algorithm()).isEqualTo("RS256");
  }

  @Test
  void rejectsNullRotationInterval() {
    assertThatThrownBy(() -> new SigningKeyProperties(null, Duration.ofDays(7), "RS256", "secret"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("rotation-interval");
  }

  @Test
  void rejectsZeroRotationInterval() {
    assertThatThrownBy(() -> new SigningKeyProperties(
        Duration.ZERO, Duration.ofDays(7), "RS256", "secret"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("rotation-interval");
  }

  @Test
  void rejectsNegativeRotationInterval() {
    assertThatThrownBy(() -> new SigningKeyProperties(
        Duration.ofSeconds(-1), Duration.ofDays(7), "RS256", "secret"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("rotation-interval");
  }

  @Test
  void rejectsNullGracePeriod() {
    assertThatThrownBy(() -> new SigningKeyProperties(Duration.ofDays(30), null, "RS256", "secret"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("grace-period");
  }

  @Test
  void rejectsZeroGracePeriod() {
    assertThatThrownBy(() -> new SigningKeyProperties(
        Duration.ofDays(30), Duration.ZERO, "RS256", "secret"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("grace-period");
  }

  @Test
  void rejectsNegativeGracePeriod() {
    assertThatThrownBy(() -> new SigningKeyProperties(
        Duration.ofDays(30), Duration.ofMillis(-1), "RS256", "secret"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("grace-period");
  }

  @Test
  void rejectsUnsupportedAlgorithm() {
    assertThatThrownBy(() -> new SigningKeyProperties(
        Duration.ofDays(30), Duration.ofDays(7), "ES256", "secret"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("RS256");
  }

  @Test
  void rejectsNullAlgorithm() {
    assertThatThrownBy(() -> new SigningKeyProperties(
        Duration.ofDays(30), Duration.ofDays(7), null, "secret"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("RS256");
  }

  @Test
  void rejectsBlankEncryptionKey() {
    assertThatThrownBy(() -> new SigningKeyProperties(
        Duration.ofDays(30), Duration.ofDays(7), "RS256", "   "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("encryption-key");
  }

  @Test
  void rejectsNullEncryptionKey() {
    assertThatThrownBy(() -> new SigningKeyProperties(
        Duration.ofDays(30), Duration.ofDays(7), "RS256", null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("encryption-key");
  }
}
