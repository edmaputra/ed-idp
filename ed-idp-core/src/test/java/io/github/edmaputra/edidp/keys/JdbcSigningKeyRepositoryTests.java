package io.github.edmaputra.edidp.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Integration tests for {@link JdbcSigningKeyRepository} against H2 with Liquibase schema.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:authdb_signing_keys;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
    "edidp.seeding.enabled=false"
})
class JdbcSigningKeyRepositoryTests {

  private static final Instant CREATED_AT = Instant.parse("2026-12-27T10:00:00Z");

  @Autowired
  private SigningKeyRepository repository;

  @Autowired
  private SigningKeyProperties signingKeyProperties;

  @Autowired
  private PrivateKeyCipher privateKeyCipher;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  @BeforeEach
  void clearSigningKeys() {
    jdbcTemplate.update("DELETE FROM signing_keys");
  }

  @Test
  void insertAndFindByTenantAndKidRoundTripsAllFields() {
    String tenantId = uniqueTenant();
    String kid = uniqueKid();
    Instant activatedAt = Instant.parse("2026-12-27T10:05:00Z");
    Instant rotationDueAt = Instant.parse("2027-01-26T10:05:00Z");
    SigningKey key = key(
        tenantId, kid, SigningKeyStatus.ACTIVE, activatedAt, null, rotationDueAt);

    repository.insert(key);

    assertThat(repository.findByTenantAndKid(tenantId, kid)).contains(key);
    assertThat(repository.findByTenantAndKid("other-" + tenantId, kid)).isEmpty();
    assertThat(repository.findByTenantAndKid(tenantId, "missing-kid")).isEmpty();
  }

  @Test
  void findByTenantAndStatusFiltersByTenantAndStatus() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();
    SigningKey activeA = key(
        tenantA, uniqueKid(), SigningKeyStatus.ACTIVE, CREATED_AT, null, CREATED_AT);
    SigningKey nextA = key(tenantA, uniqueKid(), SigningKeyStatus.NEXT, null, null, null);
    SigningKey activeB = key(
        tenantB, uniqueKid(), SigningKeyStatus.ACTIVE, CREATED_AT, null, CREATED_AT);
    repository.insert(activeA);
    repository.insert(nextA);
    repository.insert(activeB);

    assertThat(repository.findByTenantAndStatus(tenantA, SigningKeyStatus.ACTIVE))
        .containsExactly(activeA);
    assertThat(repository.findByTenantAndStatus(tenantA, SigningKeyStatus.NEXT))
        .containsExactly(nextA);
    assertThat(repository.findByTenantAndStatus(tenantA, SigningKeyStatus.RETIRED)).isEmpty();
    assertThat(repository.findByTenantAndStatus(tenantB, SigningKeyStatus.ACTIVE))
        .containsExactly(activeB);
  }

  @Test
  void tenantIsolationPreventsCrossTenantReadUpdateAndDelete() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();
    SigningKey keyA = key(
        tenantA, uniqueKid(), SigningKeyStatus.ACTIVE, CREATED_AT, null, CREATED_AT);
    SigningKey keyB = key(
        tenantB, uniqueKid(), SigningKeyStatus.ACTIVE, CREATED_AT, null, CREATED_AT);
    repository.insert(keyA);
    repository.insert(keyB);

    assertThat(repository.findByTenantAndKid(tenantA, keyB.kid())).isEmpty();
    assertThat(repository.findByTenantAndStatus(tenantA, SigningKeyStatus.ACTIVE))
        .containsExactly(keyA);

    repository.updateStatus(
        tenantA,
        keyB.kid(),
        SigningKeyStatus.RETIRED,
        CREATED_AT,
        CREATED_AT.plusSeconds(60),
        null);
    repository.deleteByTenantAndKid(tenantA, keyB.kid());

    assertThat(repository.findByTenantAndKid(tenantB, keyB.kid())).contains(keyB);
    assertThat(repository.findByTenantAndStatus(tenantB, SigningKeyStatus.ACTIVE))
        .containsExactly(keyB);
  }

  @Test
  void insertRejectsDuplicateLifecycleSlotWithinTenantButAllowsOtherTenants() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();
    repository.insert(key(
        tenantA, uniqueKid(), SigningKeyStatus.ACTIVE, CREATED_AT, null, CREATED_AT));

    assertThatThrownBy(() -> repository.insert(key(
        tenantA, uniqueKid(), SigningKeyStatus.ACTIVE, CREATED_AT, null, CREATED_AT)))
        .isInstanceOf(DataIntegrityViolationException.class);

    repository.insert(key(
        tenantB, uniqueKid(), SigningKeyStatus.ACTIVE, CREATED_AT, null, CREATED_AT));
    assertThat(repository.findByTenantAndStatus(tenantB, SigningKeyStatus.ACTIVE)).hasSize(1);
  }

  @Test
  void findPublishableByTenantIncludesActiveNextAndUnexpiredRetiredOnly() {
    Instant now = Instant.parse("2026-12-27T12:00:00Z");
    String tenant = uniqueTenant();
    String otherTenant = uniqueTenant();

    SigningKey active = key(
        tenant,
        uniqueKid(),
        SigningKeyStatus.ACTIVE,
        now.minusSeconds(100),
        null,
        now.plusSeconds(1000));
    SigningKey next = key(tenant, uniqueKid(), SigningKeyStatus.NEXT, null, null, null);
    SigningKey retiredFuture = key(
        tenant,
        uniqueKid(),
        SigningKeyStatus.RETIRED,
        now.minusSeconds(200),
        now.plusSeconds(60),
        null);
    SigningKey retiredPast = key(
        tenant,
        uniqueKid(),
        SigningKeyStatus.RETIRED,
        now.minusSeconds(300),
        now.minusSeconds(1),
        null);
    SigningKey retiredExactlyNow = key(
        tenant,
        uniqueKid(),
        SigningKeyStatus.RETIRED,
        now.minusSeconds(400),
        now,
        null);
    SigningKey otherTenantRetiredFuture = key(
        otherTenant,
        uniqueKid(),
        SigningKeyStatus.RETIRED,
        now.minusSeconds(200),
        now.plusSeconds(60),
        null);

    repository.insert(active);
    repository.insert(next);
    repository.insert(retiredFuture);
    repository.insert(retiredPast);
    repository.insert(retiredExactlyNow);
    repository.insert(otherTenantRetiredFuture);

    assertThat(repository.findPublishableByTenant(tenant, now))
        .containsExactlyInAnyOrder(active, next, retiredFuture);
    assertThat(repository.findPublishableByTenant(otherTenant, now))
        .containsExactly(otherTenantRetiredFuture);
  }

  @Test
  void updateStatusUpdatesFieldsAndTransitionsLifecycleSlot() {
    String tenant = uniqueTenant();
    String kid = uniqueKid();
    repository.insert(key(tenant, kid, SigningKeyStatus.NEXT, null, null, null));

    Instant activatedAt = Instant.parse("2026-12-27T12:00:00Z");
    Instant rotationDueAt = Instant.parse("2027-01-26T12:00:00Z");
    repository.updateStatus(tenant, kid, SigningKeyStatus.ACTIVE, activatedAt, null, rotationDueAt);

    SigningKey active = repository.findByTenantAndKid(tenant, kid).orElseThrow();
    assertThat(active.status()).isEqualTo(SigningKeyStatus.ACTIVE);
    assertThat(active.activatedAt()).isEqualTo(activatedAt);
    assertThat(active.retiredUntil()).isNull();
    assertThat(active.rotationDueAt()).isEqualTo(rotationDueAt);
    assertThat(lifecycleSlotOf(tenant, kid)).isEqualTo("ACTIVE");

    repository.insert(key(tenant, uniqueKid(), SigningKeyStatus.NEXT, null, null, null));
    assertThatThrownBy(() -> repository.insert(key(
        tenant, uniqueKid(), SigningKeyStatus.ACTIVE, activatedAt, null, rotationDueAt)))
        .isInstanceOf(DataIntegrityViolationException.class);

    Instant retiredUntil = activatedAt.plus(Duration.ofDays(7));
    repository.updateStatus(
        tenant, kid, SigningKeyStatus.RETIRED, activatedAt, retiredUntil, rotationDueAt);

    SigningKey retired = repository.findByTenantAndKid(tenant, kid).orElseThrow();
    assertThat(retired.status()).isEqualTo(SigningKeyStatus.RETIRED);
    assertThat(retired.retiredUntil()).isEqualTo(retiredUntil);
    assertThat(lifecycleSlotOf(tenant, kid)).isEqualTo(kid);

    repository.insert(key(
        tenant, uniqueKid(), SigningKeyStatus.ACTIVE, activatedAt, null, rotationDueAt));
    assertThat(repository.findByTenantAndStatus(tenant, SigningKeyStatus.ACTIVE)).hasSize(1);
  }

  @Test
  void deleteExpiredRetiredRemovesOnlyExpiredRetiredKeys() {
    Instant now = Instant.parse("2026-12-27T12:00:00Z");
    String tenant = uniqueTenant();
    SigningKey active = key(
        tenant, uniqueKid(), SigningKeyStatus.ACTIVE, now.minusSeconds(10), null, now.plusSeconds(100));
    SigningKey next = key(tenant, uniqueKid(), SigningKeyStatus.NEXT, null, null, null);
    SigningKey retiredPast = key(
        tenant, uniqueKid(), SigningKeyStatus.RETIRED, now.minusSeconds(100), now.minusSeconds(1), null);
    SigningKey retiredAtNow = key(
        tenant, uniqueKid(), SigningKeyStatus.RETIRED, now.minusSeconds(100), now, null);
    SigningKey retiredFuture = key(
        tenant, uniqueKid(), SigningKeyStatus.RETIRED, now.minusSeconds(100), now.plusSeconds(10), null);
    String otherTenant = uniqueTenant();
    SigningKey otherTenantExpired = key(
        otherTenant, uniqueKid(), SigningKeyStatus.RETIRED, now.minusSeconds(100), now.minusSeconds(1), null);
    repository.insert(active);
    repository.insert(next);
    repository.insert(retiredPast);
    repository.insert(retiredAtNow);
    repository.insert(retiredFuture);
    repository.insert(otherTenantExpired);

    int deleted = repository.deleteExpiredRetired(tenant, now);

    assertThat(deleted).isEqualTo(2);
    assertThat(repository.findByTenantAndKid(tenant, retiredPast.kid())).isEmpty();
    assertThat(repository.findByTenantAndKid(tenant, retiredAtNow.kid())).isEmpty();
    assertThat(repository.findByTenantAndKid(tenant, retiredFuture.kid())).contains(retiredFuture);
    assertThat(repository.findByTenantAndKid(tenant, active.kid())).contains(active);
    assertThat(repository.findByTenantAndKid(tenant, next.kid())).contains(next);
    assertThat(repository.findByTenantAndKid(otherTenant, otherTenantExpired.kid()))
        .contains(otherTenantExpired);
  }

  @Test
  void findTenantIdsWithDueActiveKeysReturnsOnlyDueActiveTenants() {
    Instant now = Instant.parse("2026-12-27T12:00:00Z");
    String duePast = uniqueTenant();
    String dueNow = uniqueTenant();
    String dueFuture = uniqueTenant();
    String noDue = uniqueTenant();
    String onlyNextDue = uniqueTenant();
    String onlyRetiredDue = uniqueTenant();
    repository.insert(key(
        duePast, uniqueKid(), SigningKeyStatus.ACTIVE, now.minusSeconds(100), null, now.minusSeconds(1)));
    repository.insert(key(
        dueNow, uniqueKid(), SigningKeyStatus.ACTIVE, now.minusSeconds(100), null, now));
    repository.insert(key(
        dueFuture, uniqueKid(), SigningKeyStatus.ACTIVE, now.minusSeconds(100), null, now.plusSeconds(1)));
    repository.insert(key(
        noDue, uniqueKid(), SigningKeyStatus.ACTIVE, now.minusSeconds(100), null, null));
    repository.insert(key(
        onlyNextDue, uniqueKid(), SigningKeyStatus.NEXT, null, null, now.minusSeconds(1)));
    repository.insert(key(
        onlyRetiredDue,
        uniqueKid(),
        SigningKeyStatus.RETIRED,
        now.minusSeconds(100),
        now.plusSeconds(60),
        now.minusSeconds(1)));

    assertThat(repository.findTenantIdsWithDueActiveKeys(now))
        .containsExactlyInAnyOrder(duePast, dueNow);
  }

  @Test
  void findTenantIdsWithExpiredRetiredKeysReturnsOnlyTenantsWithExpiredRetiredKeys() {
    Instant now = Instant.parse("2026-12-27T12:00:00Z");
    String expiredPast = uniqueTenant();
    String expiredNow = uniqueTenant();
    String unexpired = uniqueTenant();
    String activeOnly = uniqueTenant();
    String nextOnly = uniqueTenant();
    repository.insert(key(
        expiredPast, uniqueKid(), SigningKeyStatus.RETIRED, now.minusSeconds(100), now.minusSeconds(1), null));
    repository.insert(key(
        expiredNow, uniqueKid(), SigningKeyStatus.RETIRED, now.minusSeconds(100), now, null));
    repository.insert(key(
        unexpired, uniqueKid(), SigningKeyStatus.RETIRED, now.minusSeconds(100), now.plusSeconds(1), null));
    repository.insert(key(
        activeOnly, uniqueKid(), SigningKeyStatus.ACTIVE, now.minusSeconds(10), null, now.plusSeconds(60)));
    repository.insert(key(
        nextOnly, uniqueKid(), SigningKeyStatus.NEXT, null, null, null));

    assertThat(repository.findTenantIdsWithExpiredRetiredKeys(now))
        .containsExactlyInAnyOrder(expiredPast, expiredNow);
  }

  @Test
  void signingKeyPropertiesAndCipherBeanAreWired() {
    assertThat(signingKeyProperties.rotationInterval()).isEqualTo(Duration.ofDays(30));
    assertThat(signingKeyProperties.gracePeriod()).isEqualTo(Duration.ofDays(7));
    assertThat(signingKeyProperties.algorithm()).isEqualTo("RS256");
    assertThat(signingKeyProperties.encryptionKey()).isNotBlank();
    assertThat(privateKeyCipher).isInstanceOf(AesGcmPrivateKeyCipher.class);
  }

  private String lifecycleSlotOf(String tenantId, String kid) {
    return jdbcTemplate.queryForObject(
        "SELECT lifecycle_slot FROM signing_keys WHERE tenant_id = ? AND kid = ?",
        String.class,
        tenantId,
        kid);
  }

  private static String uniqueTenant() {
    return "tenant-" + UUID.randomUUID();
  }

  private static String uniqueKid() {
    return "kid-" + UUID.randomUUID();
  }

  private static SigningKey key(
      String tenantId,
      String kid,
      SigningKeyStatus status,
      Instant activatedAt,
      Instant retiredUntil,
      Instant rotationDueAt) {
    return new SigningKey(
        kid,
        tenantId,
        "RS256",
        status,
        "{\"kid\":\"" + kid + "\",\"kty\":\"RSA\"}",
        "v1:encrypted-" + kid,
        CREATED_AT,
        activatedAt,
        retiredUntil,
        rotationDueAt);
  }
}
