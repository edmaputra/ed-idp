package io.github.edmaputra.edidp.keys;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable domain value representing a tenant-scoped signing key record.
 *
 * @param kid unique key identifier published in JWK and JWS headers
 * @param tenantId owning tenant identifier
 * @param algorithm signing algorithm, typically {@code RS256}
 * @param status current lifecycle status
 * @param publicJwk public JWK JSON containing no private key fields
 * @param privateJwkEncrypted encrypted private JWK payload
 * @param createdAt timestamp when the key was created
 * @param activatedAt timestamp when the key became active, or {@code null}
 * @param retiredUntil timestamp until which a retired key remains publishable, or {@code null}
 * @param rotationDueAt timestamp when an active key becomes due for rotation, or {@code null}
 *
 * @author edmaputra
 * @since 0.0.1
 */
public record SigningKey(
    String kid,
    String tenantId,
    String algorithm,
    SigningKeyStatus status,
    String publicJwk,
    String privateJwkEncrypted,
    Instant createdAt,
    Instant activatedAt,
    Instant retiredUntil,
    Instant rotationDueAt) {

  public SigningKey {
    if (kid == null || kid.isBlank()) {
      throw new IllegalArgumentException("kid must not be blank");
    }
    if (tenantId == null || tenantId.isBlank()) {
      throw new IllegalArgumentException("tenantId must not be blank");
    }
    if (algorithm == null || algorithm.isBlank()) {
      throw new IllegalArgumentException("algorithm must not be blank");
    }
    status = Objects.requireNonNull(status, "status must not be null");
    if (publicJwk == null || publicJwk.isBlank()) {
      throw new IllegalArgumentException("publicJwk must not be blank");
    }
    if (privateJwkEncrypted == null || privateJwkEncrypted.isBlank()) {
      throw new IllegalArgumentException("privateJwkEncrypted must not be blank");
    }
    createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
  }

  @Override
  public String toString() {
    return "SigningKey[kid=" + kid
        + ", tenantId=" + tenantId
        + ", algorithm=" + algorithm
        + ", status=" + status
        + ", createdAt=" + createdAt
        + ", activatedAt=" + activatedAt
        + ", retiredUntil=" + retiredUntil
        + ", rotationDueAt=" + rotationDueAt + "]";
  }
}
