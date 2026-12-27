package io.github.edmaputra.edidp.keys;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Public-safe summarized view of a tenant's signing keys, exposing metadata only.
 *
 * @param tenantId owning tenant identifier
 * @param active current active signing key metadata, or {@code null} if not yet provisioned
 * @param next prepared next signing key metadata, or {@code null} if not yet provisioned
 * @param retired retired signing key metadata entries
 *
 * @author edmaputra
 * @since 0.0.1
 */
public record SigningKeySummary(
    String tenantId,
    KeyInfo active,
    KeyInfo next,
    List<KeyInfo> retired) {

  public SigningKeySummary {
    if (tenantId == null || tenantId.isBlank()) {
      throw new IllegalArgumentException("tenantId must not be blank");
    }
    retired = retired == null ? List.of() : List.copyOf(retired);
  }

  /**
   * Public-safe metadata for a single signing key.
   *
   * @param kid unique key identifier
   * @param algorithm signing algorithm
   * @param status lifecycle status
   * @param createdAt timestamp when the key was created
   * @param activatedAt timestamp when the key became active, or {@code null}
   * @param retiredUntil timestamp until which the key remains publishable, or {@code null}
   * @param rotationDueAt timestamp when the key becomes due for rotation, or {@code null}
   *
   * @author edmaputra
   * @since 0.0.1
   */
  public record KeyInfo(
      String kid,
      String algorithm,
      SigningKeyStatus status,
      Instant createdAt,
      Instant activatedAt,
      Instant retiredUntil,
      Instant rotationDueAt) {

    public KeyInfo {
      if (kid == null || kid.isBlank()) {
        throw new IllegalArgumentException("kid must not be blank");
      }
      if (algorithm == null || algorithm.isBlank()) {
        throw new IllegalArgumentException("algorithm must not be blank");
      }
      status = Objects.requireNonNull(status, "status must not be null");
      createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    /**
     * Maps a signing key to its public-safe metadata.
     *
     * @param key domain key record
     * @return key metadata without private key material
     */
    public static KeyInfo from(SigningKey key) {
      Objects.requireNonNull(key, "key must not be null");
      return new KeyInfo(
          key.kid(),
          key.algorithm(),
          key.status(),
          key.createdAt(),
          key.activatedAt(),
          key.retiredUntil(),
          key.rotationDueAt());
    }
  }
}
