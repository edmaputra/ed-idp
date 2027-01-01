package io.github.edmaputra.edidp.consent;

import io.github.edmaputra.iam.domain.security.RedirectUriPolicy;
import java.net.URI;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.stereotype.Service;

/**
 * Service resolving OAuth2 clients and validating redirect URIs for the consent flow.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@Service
@Slf4j
public class ConsentClientService {

  private final RegisteredClientRepository registeredClientRepository;

  public ConsentClientService(RegisteredClientRepository registeredClientRepository) {
    this.registeredClientRepository = Objects.requireNonNull(
        registeredClientRepository,
        "registeredClientRepository must not be null");
  }

  /**
   * Resolves a registered OAuth2 client by its public client identifier.
   *
   * @param clientId public client identifier
   * @return consent client details, or empty when the client is unknown
   */
  public Optional<ConsentClient> findClient(String clientId) {
    if (clientId == null || clientId.isBlank()) {
      return Optional.empty();
    }
    RegisteredClient registeredClient = registeredClientRepository.findByClientId(clientId);
    if (registeredClient == null) {
      return Optional.empty();
    }
    return Optional.of(new ConsentClient(
        registeredClient.getId(),
        registeredClient.getClientName(),
        registeredClient.getRedirectUris()));
  }

  /**
   * Checks whether a redirect URI is permitted for the given consent client.
   *
   * @param client resolved consent client
   * @param redirectUri requested redirect URI
   * @return {@code true} when the redirect URI is registered or matches an allowed host
   */
  public boolean isAllowedRedirectUri(ConsentClient client, String redirectUri) {
    if (redirectUri == null || redirectUri.isBlank()) {
      return false;
    }

    String trimmed = redirectUri.trim();
    String lower = trimmed.toLowerCase();
    if (lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("vbscript:")) {
      return false;
    }
    if (trimmed.startsWith("//") || trimmed.startsWith("/\\") || trimmed.contains("\\")) {
      return false;
    }

    Set<String> configuredUris = client.redirectUris();
    if (configuredUris.contains(trimmed)) {
      return true;
    }

    try {
      URI uri = URI.create(trimmed);
      String host = uri.getHost();
      if (host != null && !host.isBlank()) {
        RedirectUriPolicy policy = RedirectUriPolicy.of(configuredUris);
        return policy.isAllowedHost(host);
      }
    } catch (Exception ex) {
      log.debug("Error parsing redirect_uri {}: {}", trimmed, ex.getMessage());
    }

    return false;
  }
}
