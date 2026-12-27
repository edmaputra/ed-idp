package io.github.edmaputra.edidp.keys;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for per-tenant signing key lifecycle and at-rest encryption.
 *
 * @param rotationInterval interval after which an active signing key becomes due for rotation
 * @param gracePeriod duration a retired signing key remains published for token verification
 * @param algorithm signing algorithm; only {@code RS256} is supported
 * @param encryptionKey secret used to derive the AES-256 key protecting private JWK material
 *
 * @author edmaputra
 * @since 0.0.1
 */
@ConfigurationProperties(prefix = "app.signing-keys")
public record SigningKeyProperties(
    Duration rotationInterval,
    Duration gracePeriod,
    String algorithm,
    String encryptionKey) {

  public static final String DEFAULT_ALGORITHM = "RS256";

  public static final Duration DEFAULT_ROTATION_INTERVAL = Duration.ofDays(30);

  public static final Duration DEFAULT_GRACE_PERIOD = Duration.ofDays(7);

  public static final String DEV_ENCRYPTION_KEY = "ed-idp-dev-signing-key-encryption-secret-change-me";

  public SigningKeyProperties {
    if (rotationInterval == null || rotationInterval.isZero() || rotationInterval.isNegative()) {
      throw new IllegalArgumentException(
          "app.signing-keys.rotation-interval must be a positive duration");
    }
    if (gracePeriod == null || gracePeriod.isZero() || gracePeriod.isNegative()) {
      throw new IllegalArgumentException(
          "app.signing-keys.grace-period must be a positive duration");
    }
    algorithm = algorithm == null ? null : algorithm.trim();
    if (!DEFAULT_ALGORITHM.equals(algorithm)) {
      throw new IllegalArgumentException(
          "Only RS256 is supported for app.signing-keys.algorithm");
    }
    if (encryptionKey == null || encryptionKey.isBlank()) {
      throw new IllegalArgumentException(
          "app.signing-keys.encryption-key must not be blank");
    }
  }

  /**
   * Creates the documented development defaults.
   *
   * @return properties using the default rotation, grace, algorithm, and development encryption key
   */
  public static SigningKeyProperties defaults() {
    return new SigningKeyProperties(
        DEFAULT_ROTATION_INTERVAL,
        DEFAULT_GRACE_PERIOD,
        DEFAULT_ALGORITHM,
        DEV_ENCRYPTION_KEY);
  }
}
