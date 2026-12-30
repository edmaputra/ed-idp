package io.github.edmaputra.edidp.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;
import io.github.edmaputra.edidp.integration.AuthServerIntegrationTests;
import io.github.edmaputra.edidp.tenancy.TenantContext;

/**
 * Integration tests for tenant-aware signing key wiring into JWKS endpoints, token signing, and
 * verification.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:authdb_tenant_jwk_wiring;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
    })
class TenantJwkWiringIntegrationTests extends AuthServerIntegrationTests {

  private static final List<String> PRIVATE_JWK_FIELDS =
      List.of("d", "p", "q", "dp", "dq", "qi");

  @Autowired
  private SigningKeyService signingKeyService;

  @Autowired
  private SigningKeyRepository signingKeyRepository;

  @Autowired
  private RegisteredClientRepository registeredClientRepository;

  @Autowired
  private PasswordEncoder passwordEncoder;

  @Autowired
  private JwtDecoder jwtDecoder;

  @Test
  void tenantJwksEndpointsAreIsolatedAndPublishOnlyPublicKeys() throws Exception {
    String tenantA = uniqueTenant("tenant-a");
    String tenantB = uniqueTenant("tenant-b");

    JsonNode keysA = fetchTenantJwks(tenantA);
    JsonNode keysB = fetchTenantJwks(tenantB);
    JsonNode defaultKeys = fetchDefaultJwks();
    JsonNode demoPathKeys = fetchTenantJwks("demo");

    assertThat(keysA.size()).isEqualTo(2);
    assertThat(keysB.size()).isEqualTo(2);
    assertPublicOnly(keysA);
    assertPublicOnly(keysB);
    assertPublicOnly(defaultKeys);
    assertPublicOnly(demoPathKeys);

    Set<String> kidsA = kids(keysA);
    Set<String> kidsB = kids(keysB);
    Set<String> defaultKids = kids(defaultKeys);
    Set<String> demoPathKids = kids(demoPathKeys);

    assertThat(kidsA).isNotEmpty().doesNotContainAnyElementsOf(kidsB);
    assertThat(kidsB).isNotEmpty().doesNotContainAnyElementsOf(kidsA);
    assertThat(defaultKids).isNotEmpty().isEqualTo(demoPathKids);
    assertThat(defaultKids).doesNotContainAnyElementsOf(kidsA).doesNotContainAnyElementsOf(kidsB);
  }

  @Test
  void tenantTokensCarryDistinctActiveKidsAndVerifyOnlyWithinTenant() throws Exception {
    String tenantA = uniqueTenant("tenant-a");
    String tenantB = uniqueTenant("tenant-b");
    String clientIdA = uniqueClientId();
    String clientIdB = uniqueClientId();
    String secretA = "secret-" + UUID.randomUUID();
    String secretB = "secret-" + UUID.randomUUID();
    ensureTenantClient(tenantA, clientIdA, secretA);
    ensureTenantClient(tenantB, clientIdB, secretB);

    String tokenA = requestClientCredentialsToken(tenantA, clientIdA, secretA);
    String tokenB = requestClientCredentialsToken(tenantB, clientIdB, secretB);

    String kidA = headerKid(tokenA);
    String kidB = headerKid(tokenB);
    assertThat(kidA).isNotBlank().isNotEqualTo(kidB);
    assertThat(kidB).isNotBlank();
    assertThat(kidA).isEqualTo(signingKeyService.status(tenantA).active().kid());
    assertThat(kidB).isEqualTo(signingKeyService.status(tenantB).active().kid());

    Jwt jwtA = TenantContext.callWithTenant(tenantA, () -> jwtDecoder.decode(tokenA));
    Jwt jwtB = TenantContext.callWithTenant(tenantB, () -> jwtDecoder.decode(tokenB));
    assertThat(jwtA.getHeaders()).containsEntry("kid", kidA);
    assertThat(jwtA.getClaimAsString("tenant_id")).isEqualTo(tenantA);
    assertThat(jwtB.getHeaders()).containsEntry("kid", kidB);
    assertThat(jwtB.getClaimAsString("tenant_id")).isEqualTo(tenantB);

    assertThatThrownBy(() ->
        TenantContext.callWithTenant(tenantB, () -> jwtDecoder.decode(tokenA)))
        .isInstanceOf(JwtException.class);
    assertThatThrownBy(() ->
        TenantContext.callWithTenant(tenantA, () -> jwtDecoder.decode(tokenB)))
        .isInstanceOf(JwtException.class);
  }

  @Test
  void rotationPreservesOldTokenVerificationDuringGraceAndSignsNewTokensWithNewKid()
      throws Exception {
    String tenant = uniqueTenant("tenant-rotate");
    String clientId = uniqueClientId();
    String secret = "secret-" + UUID.randomUUID();
    ensureTenantClient(tenant, clientId, secret);

    String oldToken = requestClientCredentialsToken(tenant, clientId, secret);
    String oldKid = headerKid(oldToken);
    SigningKeySummary before = signingKeyService.status(tenant);
    assertThat(oldKid).isEqualTo(before.active().kid());

    SigningKeyRotationResult rotation = signingKeyService.rotateNow(tenant);
    assertThat(rotation.retired()).isNotNull();
    assertThat(rotation.retired().kid()).isEqualTo(oldKid);
    assertThat(rotation.active().kid()).isEqualTo(before.next().kid());

    Jwt decodedOld = TenantContext.callWithTenant(tenant, () -> jwtDecoder.decode(oldToken));
    assertThat(decodedOld.getHeaders()).containsEntry("kid", oldKid);

    Set<String> graceKids = kids(fetchTenantJwks(tenant));
    assertThat(graceKids).containsExactlyInAnyOrder(
        oldKid, rotation.active().kid(), rotation.next().kid());

    String newToken = requestClientCredentialsToken(tenant, clientId, secret);
    String newKid = headerKid(newToken);
    assertThat(newKid).isEqualTo(rotation.active().kid()).isNotEqualTo(oldKid);

    Jwt decodedNew = TenantContext.callWithTenant(tenant, () -> jwtDecoder.decode(newToken));
    assertThat(decodedNew.getHeaders()).containsEntry("kid", newKid);
  }

  @Test
  void provisionedKeyRowsMatchPublishedJwksKidsAcrossRequests() throws Exception {
    String tenant = uniqueTenant("tenant-persist");

    SigningKeySummary summary = signingKeyService.ensureProvisioned(tenant);
    Set<String> firstKids = kids(fetchTenantJwks(tenant));

    assertThat(firstKids).containsExactlyInAnyOrder(
        summary.active().kid(), summary.next().kid());
    SigningKey storedActive = signingKeyRepository
        .findByTenantAndKid(tenant, summary.active().kid())
        .orElseThrow();
    assertThat(storedActive.kid()).isEqualTo(summary.active().kid());
    assertThat(storedActive.status()).isEqualTo(SigningKeyStatus.ACTIVE);
    assertThat(storedActive.tenantId()).isEqualTo(tenant);
    assertThat(signingKeyService.publishableKeys(tenant))
        .extracting(RSAKey::getKeyID)
        .containsExactlyInAnyOrderElementsOf(firstKids);

    Set<String> secondKids = kids(fetchTenantJwks(tenant));
    assertThat(secondKids).isEqualTo(firstKids);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenant, SigningKeyStatus.ACTIVE))
        .hasSize(1);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenant, SigningKeyStatus.NEXT))
        .hasSize(1);
  }

  @Test
  void invalidTenantJwksRequestReturnsBadRequest() throws Exception {
    ResponseEntity<String> response = restTemplate.getForEntity(
        "/t/{tenant}/oauth2/jwks", String.class, "invalid.tenant");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    JsonNode body = objectMapper.readTree(response.getBody());
    assertThat(body.path("error").asText()).isEqualTo("invalid_request");
  }

  private JsonNode fetchTenantJwks(String tenant) throws Exception {
    ResponseEntity<String> response =
        restTemplate.getForEntity("/t/{tenant}/oauth2/jwks", String.class, tenant);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode body = objectMapper.readTree(response.getBody());
    JsonNode keys = body.path("keys");
    assertThat(keys.isArray()).isTrue();
    assertThat(keys.size()).isGreaterThan(0);
    return keys;
  }

  private JsonNode fetchDefaultJwks() throws Exception {
    ResponseEntity<String> response = restTemplate.getForEntity("/oauth2/jwks", String.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode body = objectMapper.readTree(response.getBody());
    JsonNode keys = body.path("keys");
    assertThat(keys.isArray()).isTrue();
    assertThat(keys.size()).isGreaterThan(0);
    return keys;
  }

  private static Set<String> kids(JsonNode keys) {
    Set<String> kids = new LinkedHashSet<>();
    for (JsonNode key : keys) {
      kids.add(key.path("kid").asText());
    }
    return kids;
  }

  private static void assertPublicOnly(JsonNode keys) {
    for (JsonNode key : keys) {
      assertThat(key.path("kty").asText()).isEqualTo("RSA");
      assertThat(key.path("kid").asText()).isNotBlank();
      for (String privateField : PRIVATE_JWK_FIELDS) {
        assertThat(key.has(privateField))
            .as("JWKS must not contain private JWK field '%s'", privateField)
            .isFalse();
      }
    }
  }

  private String requestClientCredentialsToken(
      String tenant,
      String clientId,
      String clientSecret) throws Exception {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", "client_credentials");
    form.add("scope", "read");

    HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(form, headers);
    ResponseEntity<String> response = restTemplate
        .withBasicAuth(clientId, clientSecret)
        .postForEntity("/t/{tenant}/oauth2/token", request, String.class, tenant);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    JsonNode body = objectMapper.readTree(response.getBody());
    String accessToken = body.path("access_token").asText();
    assertThat(accessToken).isNotBlank();
    return accessToken;
  }

  private static String headerKid(String jwt) throws Exception {
    return SignedJWT.parse(jwt).getHeader().getKeyID();
  }

  private void ensureTenantClient(String tenant, String clientId, String clientSecret) {
    TenantContext.runWithTenant(tenant, () -> {
      if (registeredClientRepository.findByClientId(clientId) != null) {
        return;
      }
      RegisteredClient client = RegisteredClient.withId(UUID.randomUUID().toString())
          .clientId(clientId)
          .clientSecret(passwordEncoder.encode(clientSecret))
          .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
          .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
          .scope("read")
          .tokenSettings(TokenSettings.builder().build())
          .build();
      registeredClientRepository.save(client);
    });
  }

  private static String uniqueTenant(String prefix) {
    return prefix + "-" + UUID.randomUUID();
  }

  private static String uniqueClientId() {
    return "client-" + UUID.randomUUID();
  }
}
