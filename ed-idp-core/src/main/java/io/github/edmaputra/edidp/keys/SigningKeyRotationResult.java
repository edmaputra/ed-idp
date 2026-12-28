package io.github.edmaputra.edidp.keys;

import java.util.Objects;

/**
 * Result of a signing key rotation, exposing public-safe key metadata only.
 *
 * @param tenantId owning tenant identifier
 * @param active newly active signing key metadata
 * @param retired previous active signing key metadata, or {@code null} when no active key existed
 *     before the rotation
 * @param next freshly prepared next signing key metadata
 *
 * @author edmaputra
 * @since 0.0.1
 */
public record SigningKeyRotationResult(
    String tenantId,
    SigningKeySummary.KeyInfo active,
    SigningKeySummary.KeyInfo retired,
    SigningKeySummary.KeyInfo next) {

  public SigningKeyRotationResult {
    if (tenantId == null || tenantId.isBlank()) {
      throw new IllegalArgumentException("tenantId must not be blank");
    }
    active = Objects.requireNonNull(active, "active must not be null");
    next = Objects.requireNonNull(next, "next must not be null");
  }
}
