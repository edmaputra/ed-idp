package io.github.edmaputra.edidp.keys;

import java.util.List;
import java.util.Objects;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.stereotype.Component;
import io.github.edmaputra.edidp.tenancy.TenantContext;

/**
 * Tenant-aware {@link JWKSource} backed by {@link SigningKeyService} and {@link TenantContext}.
 *
 * <p>Resolves the active tenant from the request-scoped {@link TenantContext} (defaulting to
 * {@code demo} for non-request callers) and exposes the tenant's publishable signing keys
 * ({@code ACTIVE}, {@code NEXT}, and unexpired {@code RETIRED}). This source is read-only: it never
 * provisions or mutates keys on verification paths. Private key material is never logged.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@Component
public class TenantJwkSource implements JWKSource<SecurityContext> {

  private static final String DEFAULT_TENANT = "demo";

  private final SigningKeyService signingKeyService;

  public TenantJwkSource(SigningKeyService signingKeyService) {
    this.signingKeyService =
        Objects.requireNonNull(signingKeyService, "signingKeyService must not be null");
  }

  @Override
  public List<JWK> get(JWKSelector jwkSelector, SecurityContext context) {
    String tenantId = TenantContext.getCurrentTenantOrDefault(DEFAULT_TENANT);
    List<RSAKey> keys = signingKeyService.publishableKeys(tenantId);
    if (keys.isEmpty()) {
      return List.of();
    }
    List<JWK> publishableKeys = List.copyOf(keys);
    JWKSet jwkSet = new JWKSet(publishableKeys);
    List<JWK> selected = jwkSelector.select(jwkSet);
    return selected == null ? List.of() : List.copyOf(selected);
  }
}
