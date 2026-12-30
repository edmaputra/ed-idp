package io.github.edmaputra.edidp.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jwt.SignedJWT;
import io.github.edmaputra.edidp.integration.AuthServerIntegrationTests;
import io.github.edmaputra.edidp.tenancy.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;

/**
 * Integration test for the grace-period lifecycle: a token signed before rotation verifies while
 * the retired key is within grace, then fails once the grace expires and the retired key is pruned.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:authdb_signing_grace_it;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
      "app.signing-keys.grace-period=7d"
    })
@Import(SigningKeyRotationGraceIntegrationTests.AdjustableClockConfig.class)
class SigningKeyRotationGraceIntegrationTests extends AuthServerIntegrationTests {

  private static final Instant BASE = Instant.parse("2026-12-27T10:00:00Z");

  private static final Duration GRACE_PERIOD = Duration.ofDays(7);

  private final SigningKeyService signingKeyService;

  private final RegisteredClientRepository registeredClientRepository;

  private final PasswordEncoder passwordEncoder;

  private final JwtDecoder jwtDecoder;

  private final AdjustableClock clock;

  @Autowired
  SigningKeyRotationGraceIntegrationTests(
      SigningKeyService signingKeyService,
      RegisteredClientRepository registeredClientRepository,
      PasswordEncoder passwordEncoder,
      JwtDecoder jwtDecoder,
      AdjustableClock clock) {
    this.signingKeyService = signingKeyService;
    this.registeredClientRepository = registeredClientRepository;
    this.passwordEncoder = passwordEncoder;
    this.jwtDecoder = jwtDecoder;
    this.clock = clock;
  }

  @Test
  void oldTokenVerifiesDuringGraceThenStopsAfterExpiryAndPrune() throws Exception {
    String tenant = "grace-" + UUID.randomUUID();
    String clientId = "client-" + UUID.randomUUID();
    String secret = "secret-" + UUID.randomUUID();
    ensureTenantClient(tenant, clientId, secret);
    clock.setInstant(BASE);

    String oldToken = requestClientCredentialsToken(tenant, clientId, secret);
    String oldKid = headerKid(oldToken);
    SigningKeySummary before = signingKeyService.status(tenant);
    assertThat(oldKid).isEqualTo(before.active().kid());
    assertThat(kids(fetchTenantJwks(tenant)))
        .containsExactlyInAnyOrder(before.active().kid(), before.next().kid());

    SigningKeyRotationResult rotation = signingKeyService.rotateNow(tenant);
    assertThat(rotation.retired()).isNotNull();
    assertThat(rotation.retired().kid()).isEqualTo(oldKid);
    assertThat(rotation.retired().retiredUntil()).isEqualTo(BASE.plus(GRACE_PERIOD));
    assertThat(rotation.active().kid()).isEqualTo(before.next().kid());

    // During grace, the retired key is published and old tokens still verify.
    assertThat(kids(fetchTenantJwks(tenant)))
        .containsExactlyInAnyOrder(
            oldKid, rotation.active().kid(), rotation.next().kid());
    assertThatCode(() -> TenantContext.callWithTenant(tenant, () -> jwtDecoder.decode(oldToken)))
        .doesNotThrowAnyException();

    String newToken = requestClientCredentialsToken(tenant, clientId, secret);
    String newKid = headerKid(newToken);
    assertThat(newKid).isEqualTo(rotation.active().kid());
    assertThat(TenantContext.callWithTenant(tenant, () -> jwtDecoder.decode(newToken))
            .getHeaders())
        .containsEntry("kid", newKid);

    // Move past the grace period and prune the retired key.
    clock.setInstant(BASE.plus(GRACE_PERIOD).plus(Duration.ofDays(1)));
    assertThat(signingKeyService.pruneExpired(tenant)).isEqualTo(1);

    assertThat(kids(fetchTenantJwks(tenant)))
        .containsExactlyInAnyOrder(rotation.active().kid(), rotation.next().kid())
        .doesNotContain(oldKid);
    assertThatThrownBy(() -> TenantContext.callWithTenant(tenant, () -> jwtDecoder.decode(oldToken)))
        .isInstanceOf(JwtException.class);
    assertThatCode(() -> TenantContext.callWithTenant(tenant, () -> jwtDecoder.decode(newToken)))
        .doesNotThrowAnyException();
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

  private static Set<String> kids(JsonNode keys) {
    Set<String> kids = new LinkedHashSet<>();
    for (JsonNode key : keys) {
      kids.add(key.path("kid").asText());
    }
    return kids;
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

  /**
   * Test configuration providing an adjustable UTC clock for deterministic grace-period control.
   *
   * @author edmaputra
   * @since 0.0.1
   */
  @TestConfiguration
  static class AdjustableClockConfig {

    @Bean
    @Primary
    AdjustableClock adjustableClock() {
      return new AdjustableClock(BASE);
    }
  }

  /**
   * Mutable UTC clock used to move time without sleeping.
   *
   * @author edmaputra
   * @since 0.0.1
   */
  static final class AdjustableClock extends Clock {

    private final ZoneId zone = ZoneOffset.UTC;

    private volatile Instant instant;

    AdjustableClock(Instant initial) {
      this.instant = Objects.requireNonNull(initial, "initial must not be null");
    }

    void setInstant(Instant newInstant) {
      this.instant = Objects.requireNonNull(newInstant, "newInstant must not be null");
    }

    @Override
    public ZoneId getZone() {
      return zone;
    }

    @Override
    public Clock withZone(ZoneId newZone) {
      return Clock.fixed(instant, newZone);
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }
}
