package io.github.edmaputra.edidp.oauth.metadata;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import io.github.edmaputra.edidp.keys.SigningKeyService;
import io.github.edmaputra.edidp.tenancy.TenantContext;

/**
 * REST controller serving per-tenant JSON Web Key Sets (JWKS).
 *
 * <p>Responses contain public JWK fields only. Tenant keys are lazily provisioned on first access
 * and ordered deterministically by the signing-key service. The resolved request tenant comes from
 * {@link TenantContext}; a path/header tenant mismatch is rejected.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@RestController
public class TenantJwksController {

  private static final Logger log = LoggerFactory.getLogger(TenantJwksController.class);

  private static final String DEFAULT_TENANT = "demo";

  private final SigningKeyService signingKeyService;

  public TenantJwksController(SigningKeyService signingKeyService) {
    this.signingKeyService =
        Objects.requireNonNull(signingKeyService, "signingKeyService must not be null");
  }

  @GetMapping(value = "/t/{tenant}/oauth2/jwks", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Map<String, Object>> jwks(@PathVariable("tenant") String tenant) {
    String resolvedTenant = TenantContext.getCurrentTenantOrDefault(DEFAULT_TENANT);
    if (!resolvedTenant.equals(tenant)) {
      log.warn(
          "Rejected tenant JWKS request due to path/context mismatch pathTenant={} resolvedTenant={}",
          tenant,
          resolvedTenant);
      return invalidTenantResponse();
    }
    try {
      signingKeyService.ensureProvisioned(resolvedTenant);
    } catch (IllegalArgumentException exception) {
      log.warn(
          "Rejected tenant JWKS request for invalid tenantId={}", resolvedTenant);
      return invalidTenantResponse();
    }

    List<Map<String, Object>> keys = signingKeyService.publishableKeys(resolvedTenant).stream()
        .map(RSAKey::toPublicJWK)
        .map(JWK::toJSONObject)
        .toList();
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("keys", keys);
    return ResponseEntity.ok(body);
  }

  private static ResponseEntity<Map<String, Object>> invalidTenantResponse() {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("error", "invalid_request");
    body.put("error_description", "Invalid tenant identifier");
    return ResponseEntity.badRequest().body(body);
  }
}
