package io.github.edmaputra.edidp.consent;

import java.util.Set;

/**
 * Resolved OAuth2 client details required by the interactive consent flow.
 *
 * @param registeredClientId internal registered client identifier
 * @param clientName display name configured for the client, or {@code null} when unset
 * @param redirectUris configured redirect URIs
 * @author edmaputra
 * @since 0.0.1
 */
public record ConsentClient(
    String registeredClientId,
    String clientName,
    Set<String> redirectUris) {

  public ConsentClient {
    if (registeredClientId == null || registeredClientId.isBlank()) {
      throw new IllegalArgumentException("registeredClientId must not be blank");
    }
    redirectUris = redirectUris == null ? Set.of() : Set.copyOf(redirectUris);
  }
}
