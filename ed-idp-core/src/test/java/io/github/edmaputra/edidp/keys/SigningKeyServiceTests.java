package io.github.edmaputra.edidp.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.jwk.RSAKey;
import io.github.edmaputra.edidp.audit.AuditEventRepository;
import io.github.edmaputra.edidp.audit.SecurityAuditAction;
import io.github.edmaputra.edidp.audit.SecurityAuditEvent;
import io.github.edmaputra.edidp.audit.SecurityAuditStatus;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests for {@link SigningKeyService} lifecycle, rotation, concurrency, and isolation.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:authdb_signing_key_service;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
    "edidp.seeding.enabled=false"
})
@Import(SigningKeyServiceTests.ClockTestConfig.class)
class SigningKeyServiceTests {

  private static final Instant BASE = Instant.parse("2026-12-27T10:00:00Z");

  private static final Duration ROTATION_INTERVAL = Duration.ofDays(30);

  private static final Duration GRACE_PERIOD = Duration.ofDays(7);

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private static final List<String> PRIVATE_JWK_FIELDS =
      List.of("d", "p", "q", "dp", "dq", "qi");

  @Autowired
  private SigningKeyService signingKeyService;

  @Autowired
  private SigningKeyRepository signingKeyRepository;

  @Autowired
  private SigningKeyProperties signingKeyProperties;

  @Autowired
  private PrivateKeyCipher privateKeyCipher;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  @Autowired
  private MutableClock clock;

  @Autowired
  private AuditEventRepository auditEventRepository;

  @BeforeEach
  void resetState() {
    jdbcTemplate.update("DELETE FROM signing_keys");
    auditEventRepository.clear();
    clock.setInstant(BASE);
  }

  @Test
  void ensureProvisionedCreatesActiveAndNextWithEncryptedPrivateMaterial() {
    String tenantId = uniqueTenant();

    SigningKeySummary summary = signingKeyService.ensureProvisioned(tenantId);

    assertThat(summary.tenantId()).isEqualTo(tenantId);
    assertThat(summary.active()).isNotNull();
    assertThat(summary.active().status()).isEqualTo(SigningKeyStatus.ACTIVE);
    assertThat(summary.active().algorithm()).isEqualTo("RS256");
    assertThat(summary.active().createdAt()).isEqualTo(BASE);
    assertThat(summary.active().activatedAt()).isEqualTo(BASE);
    assertThat(summary.active().retiredUntil()).isNull();
    assertThat(summary.active().rotationDueAt()).isEqualTo(BASE.plus(ROTATION_INTERVAL));
    assertThat(summary.next()).isNotNull();
    assertThat(summary.next().status()).isEqualTo(SigningKeyStatus.NEXT);
    assertThat(summary.next().algorithm()).isEqualTo("RS256");
    assertThat(summary.next().createdAt()).isEqualTo(BASE);
    assertThat(summary.next().activatedAt()).isNull();
    assertThat(summary.next().retiredUntil()).isNull();
    assertThat(summary.next().rotationDueAt()).isNull();
    assertThat(summary.retired()).isEmpty();
    assertThat(summary.active().kid()).isNotEqualTo(summary.next().kid());

    SigningKey activeRow = signingKeyRepository
        .findByTenantAndKid(tenantId, summary.active().kid())
        .orElseThrow();
    SigningKey nextRow = signingKeyRepository
        .findByTenantAndKid(tenantId, summary.next().kid())
        .orElseThrow();
    assertStoredKeyEncryptedAndPublicOnly(activeRow);
    assertStoredKeyEncryptedAndPublicOnly(nextRow);
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(2);
  }

  @Test
  void ensureProvisionedIsIdempotent() {
    String tenantId = uniqueTenant();

    SigningKeySummary first = signingKeyService.ensureProvisioned(tenantId);
    SigningKeySummary second = signingKeyService.ensureProvisioned(tenantId);

    assertThat(second).isEqualTo(first);
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(2);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.ACTIVE))
        .hasSize(1);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.NEXT))
        .hasSize(1);
  }

  @Test
  void tenantIsolationKeepsProvisionedKeysDisjoint() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();

    SigningKeySummary summaryA = signingKeyService.ensureProvisioned(tenantA);
    SigningKeySummary summaryB = signingKeyService.ensureProvisioned(tenantB);

    assertThat(summaryA.active().kid()).isNotEqualTo(summaryB.active().kid());
    assertThat(summaryA.active().kid()).isNotEqualTo(summaryB.next().kid());
    assertThat(summaryA.next().kid()).isNotEqualTo(summaryB.active().kid());
    assertThat(summaryA.next().kid()).isNotEqualTo(summaryB.next().kid());
    assertThat(totalRowsForTenant(tenantA)).isEqualTo(2);
    assertThat(totalRowsForTenant(tenantB)).isEqualTo(2);
  }

  @Test
  void invalidTenantIdIsRejectedByEveryTenantScopedMethod() {
    List<String> invalidTenantIds = List.of("", " ", "bad tenant", "tenant/one", "../tenant", "tenant.");
    for (String invalidTenantId : invalidTenantIds) {
      assertThatThrownBy(() -> signingKeyService.ensureProvisioned(invalidTenantId))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> signingKeyService.rotateNow(invalidTenantId))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> signingKeyService.rotateIfDue(invalidTenantId))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> signingKeyService.pruneExpired(invalidTenantId))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> signingKeyService.publishableKeys(invalidTenantId))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> signingKeyService.status(invalidTenantId))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> signingKeyService.ensureProvisioned(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> signingKeyService.rotateNow(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> signingKeyService.status(null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void concurrentEnsureProvisionedCreatesSingleActiveAndNextWithoutErrors() throws Exception {
    String tenantId = uniqueTenant();
    int threadCount = 2;
    ExecutorService executor = Executors.newFixedThreadPool(threadCount);
    CyclicBarrier startBarrier = new CyclicBarrier(threadCount);
    List<Future<SigningKeySummary>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < threadCount; i++) {
        futures.add(executor.submit(() -> {
          startBarrier.await(5, TimeUnit.SECONDS);
          return signingKeyService.ensureProvisioned(tenantId);
        }));
      }
      List<SigningKeySummary> summaries = new ArrayList<>();
      for (Future<SigningKeySummary> future : futures) {
        summaries.add(future.get(30, TimeUnit.SECONDS));
      }
      String activeKid = summaries.getFirst().active().kid();
      String nextKid = summaries.getFirst().next().kid();
      assertThat(summaries)
          .as("all concurrent callers observe the same provisioned keys")
          .allSatisfy(summary -> {
            assertThat(summary.active().kid()).isEqualTo(activeKid);
            assertThat(summary.next().kid()).isEqualTo(nextKid);
          });
    } finally {
      executor.shutdownNow();
    }

    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.ACTIVE))
        .hasSize(1);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.NEXT))
        .hasSize(1);
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(2);
  }

  @Test
  void concurrentRotateIfDueRotatesTenantOnlyOnce() throws Exception {
    String tenantId = uniqueTenant();
    SigningKeySummary initial = signingKeyService.ensureProvisioned(tenantId);
    clock.setInstant(BASE.plus(ROTATION_INTERVAL));
    int threadCount = 2;
    ExecutorService executor = Executors.newFixedThreadPool(threadCount);
    CyclicBarrier startBarrier = new CyclicBarrier(threadCount);
    List<Future<Optional<SigningKeyRotationResult>>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < threadCount; i++) {
        futures.add(executor.submit(() -> {
          startBarrier.await(5, TimeUnit.SECONDS);
          return signingKeyService.rotateIfDue(tenantId);
        }));
      }
      List<Optional<SigningKeyRotationResult>> results = new ArrayList<>();
      for (Future<Optional<SigningKeyRotationResult>> future : futures) {
        results.add(future.get(30, TimeUnit.SECONDS));
      }
      assertThat(results.stream().filter(Optional::isPresent).count())
          .as("exactly one concurrent caller performs the due rotation")
          .isEqualTo(1);
    } finally {
      executor.shutdownNow();
    }

    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.ACTIVE))
        .hasSize(1);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.NEXT))
        .hasSize(1);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.RETIRED))
        .hasSize(1);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.ACTIVE)
            .getFirst().kid())
        .isEqualTo(initial.next().kid());
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(3);
  }

  @Test
  void concurrentRotateNowMaintainsSingleActiveAndNextKeys() throws Exception {
    String tenantId = uniqueTenant();
    signingKeyService.ensureProvisioned(tenantId);
    int threadCount = 2;
    ExecutorService executor = Executors.newFixedThreadPool(threadCount);
    CyclicBarrier startBarrier = new CyclicBarrier(threadCount);
    List<Future<SigningKeyRotationResult>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < threadCount; i++) {
        futures.add(executor.submit(() -> {
          startBarrier.await(5, TimeUnit.SECONDS);
          return signingKeyService.rotateNow(tenantId);
        }));
      }
      for (Future<SigningKeyRotationResult> future : futures) {
        SigningKeyRotationResult result = future.get(30, TimeUnit.SECONDS);
        assertThat(result.tenantId()).isEqualTo(tenantId);
        assertThat(signingKeyRepository.findByTenantAndKid(tenantId, result.active().kid()))
            .isPresent();
        assertThat(signingKeyRepository.findByTenantAndKid(tenantId, result.next().kid()))
            .isPresent();
      }
    } finally {
      executor.shutdownNow();
    }

    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.ACTIVE))
        .hasSize(1);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.NEXT))
        .hasSize(1);
    assertThat(totalRowsForTenant(tenantId)).isBetween(3, 4);
  }

  @Test
  void provisioningAndRotationsEmitAuditEventsWithoutKeyMaterial() {
    String tenantId = uniqueTenant();
    SigningKeySummary provisioned = signingKeyService.ensureProvisioned(tenantId);

    List<SecurityAuditEvent> provisioningEvents = auditEventRepository.findByTenant(tenantId, 10);
    assertThat(provisioningEvents).hasSize(1);
    SecurityAuditEvent provisioningEvent = provisioningEvents.getFirst();
    assertThat(provisioningEvent.action()).isEqualTo(SecurityAuditAction.KEY_PROVISIONED);
    assertThat(provisioningEvent.status()).isEqualTo(SecurityAuditStatus.SUCCESS);
    assertThat(provisioningEvent.principal()).isEqualTo("system");
    assertThat(provisioningEvent.details())
        .containsEntry("activeKid", provisioned.active().kid())
        .containsEntry("nextKid", provisioned.next().kid())
        .doesNotContainKeys("privateJwk", "privateJwkEncrypted", "privateKey");
    assertThat(provisioningEvent.details().values())
        .allSatisfy(value -> assertThat(value.toString()).doesNotContain("v1:"));

    auditEventRepository.clear();
    clock.setInstant(BASE.plus(Duration.ofDays(1)));

    SigningKeyRotationResult result = signingKeyService.rotateNow(tenantId);

    List<SecurityAuditEvent> events = auditEventRepository.findByTenant(tenantId, 10);
    assertThat(events).hasSize(1);
    SecurityAuditEvent event = events.getFirst();
    assertThat(event.action()).isEqualTo(SecurityAuditAction.KEY_ROTATED);
    assertThat(event.status()).isEqualTo(SecurityAuditStatus.SUCCESS);
    assertThat(event.principal()).isEqualTo("system");
    assertThat(event.details())
        .containsEntry("activeKid", result.active().kid())
        .containsEntry("retiredKid", result.retired().kid())
        .containsEntry("nextKid", result.next().kid())
        .doesNotContainKeys("privateJwk", "privateJwkEncrypted", "privateKey");
    assertThat(event.details().values())
        .allSatisfy(value -> assertThat(value.toString()).doesNotContain("v1:"));

    clock.setInstant(BASE.plus(ROTATION_INTERVAL).plus(Duration.ofDays(2)));
    assertThat(signingKeyService.rotateIfDue(tenantId)).isPresent();
    assertThat(auditEventRepository.findByTenant(tenantId, 10)).hasSize(2);
  }

  @Test
  void rotateNowPromotesNextRetiresActiveAndGeneratesFreshNext() {
    String tenantId = uniqueTenant();
    SigningKeySummary initial = signingKeyService.ensureProvisioned(tenantId);
    String oldActiveKid = initial.active().kid();
    String oldNextKid = initial.next().kid();
    SigningKey oldActiveBefore = signingKeyRepository
        .findByTenantAndKid(tenantId, oldActiveKid)
        .orElseThrow();
    SigningKey oldNextBefore = signingKeyRepository
        .findByTenantAndKid(tenantId, oldNextKid)
        .orElseThrow();
    Instant rotateAt = BASE.plus(Duration.ofDays(10));
    clock.setInstant(rotateAt);

    SigningKeyRotationResult result = signingKeyService.rotateNow(tenantId);

    assertThat(result.tenantId()).isEqualTo(tenantId);
    assertThat(result.active().kid()).isEqualTo(oldNextKid);
    assertThat(result.active().status()).isEqualTo(SigningKeyStatus.ACTIVE);
    assertThat(result.active().activatedAt()).isEqualTo(rotateAt);
    assertThat(result.active().rotationDueAt()).isEqualTo(rotateAt.plus(ROTATION_INTERVAL));
    assertThat(result.active().retiredUntil()).isNull();
    assertThat(result.retired()).isNotNull();
    assertThat(result.retired().kid()).isEqualTo(oldActiveKid);
    assertThat(result.retired().status()).isEqualTo(SigningKeyStatus.RETIRED);
    assertThat(result.retired().activatedAt()).isEqualTo(BASE);
    assertThat(result.retired().retiredUntil()).isEqualTo(rotateAt.plus(GRACE_PERIOD));
    assertThat(result.retired().rotationDueAt()).isNull();
    assertThat(result.next().kid()).isNotIn(oldActiveKid, oldNextKid);
    assertThat(result.next().status()).isEqualTo(SigningKeyStatus.NEXT);
    assertThat(result.next().createdAt()).isEqualTo(rotateAt);
    assertThat(result.next().activatedAt()).isNull();
    assertThat(result.next().retiredUntil()).isNull();
    assertThat(result.next().rotationDueAt()).isNull();

    SigningKey activeRow = signingKeyRepository
        .findByTenantAndKid(tenantId, result.active().kid())
        .orElseThrow();
    SigningKey retiredRow = signingKeyRepository
        .findByTenantAndKid(tenantId, result.retired().kid())
        .orElseThrow();
    SigningKey nextRow = signingKeyRepository
        .findByTenantAndKid(tenantId, result.next().kid())
        .orElseThrow();
    assertThat(SigningKeySummary.KeyInfo.from(activeRow)).isEqualTo(result.active());
    assertThat(SigningKeySummary.KeyInfo.from(retiredRow)).isEqualTo(result.retired());
    assertThat(SigningKeySummary.KeyInfo.from(nextRow)).isEqualTo(result.next());
    assertThat(retiredRow.publicJwk()).isEqualTo(oldActiveBefore.publicJwk());
    assertThat(activeRow.publicJwk()).isEqualTo(oldNextBefore.publicJwk());
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.ACTIVE))
        .containsExactly(activeRow);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.NEXT))
        .containsExactly(nextRow);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.RETIRED))
        .containsExactly(retiredRow);
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(3);
  }

  @Test
  void rotateNowWithoutNextGeneratesNewActiveKey() {
    String tenantId = uniqueTenant();
    SigningKeySummary initial = signingKeyService.ensureProvisioned(tenantId);
    signingKeyRepository.deleteByTenantAndKid(tenantId, initial.next().kid());
    Instant rotateAt = BASE.plus(Duration.ofHours(1));
    clock.setInstant(rotateAt);

    SigningKeyRotationResult result = signingKeyService.rotateNow(tenantId);

    assertThat(result.retired()).isNotNull();
    assertThat(result.retired().kid()).isEqualTo(initial.active().kid());
    assertThat(result.retired().status()).isEqualTo(SigningKeyStatus.RETIRED);
    assertThat(result.active().kid()).isNotEqualTo(initial.active().kid());
    assertThat(result.active().status()).isEqualTo(SigningKeyStatus.ACTIVE);
    assertThat(result.active().activatedAt()).isEqualTo(rotateAt);
    assertThat(result.active().rotationDueAt()).isEqualTo(rotateAt.plus(ROTATION_INTERVAL));
    assertThat(result.next().kid()).isNotIn(initial.active().kid(), result.active().kid());
    assertThat(result.next().status()).isEqualTo(SigningKeyStatus.NEXT);
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(3);
  }

  @Test
  void rotateNowOnUnprovisionedTenantCreatesActiveAndNextWithoutRetiredKey() {
    String tenantId = uniqueTenant();
    Instant rotateAt = BASE.plus(Duration.ofHours(2));
    clock.setInstant(rotateAt);

    SigningKeyRotationResult result = signingKeyService.rotateNow(tenantId);

    assertThat(result.tenantId()).isEqualTo(tenantId);
    assertThat(result.retired()).isNull();
    assertThat(result.active().status()).isEqualTo(SigningKeyStatus.ACTIVE);
    assertThat(result.active().activatedAt()).isEqualTo(rotateAt);
    assertThat(result.active().rotationDueAt()).isEqualTo(rotateAt.plus(ROTATION_INTERVAL));
    assertThat(result.next().status()).isEqualTo(SigningKeyStatus.NEXT);
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(2);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.RETIRED))
        .isEmpty();
  }

  @Test
  void rotateNowDoesNotTouchOtherTenants() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();
    SigningKeySummary beforeA = signingKeyService.ensureProvisioned(tenantA);
    SigningKeySummary beforeB = signingKeyService.ensureProvisioned(tenantB);

    SigningKeyRotationResult result = signingKeyService.rotateNow(tenantA);

    assertThat(result.tenantId()).isEqualTo(tenantA);
    assertThat(result.retired()).isNotNull();
    assertThat(result.retired().kid()).isEqualTo(beforeA.active().kid());
    assertThat(signingKeyService.status(tenantB)).isEqualTo(beforeB);
    assertThat(totalRowsForTenant(tenantB)).isEqualTo(2);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantB, SigningKeyStatus.RETIRED))
        .isEmpty();
    assertThat(totalRowsForTenant(tenantA)).isEqualTo(3);
  }

  @Test
  void rotateNowPrunesExpiredRetiredKeysBeforeRotating() {
    String tenantId = uniqueTenant();
    signingKeyService.ensureProvisioned(tenantId);
    clock.setInstant(BASE.plus(Duration.ofDays(10)));
    SigningKeyRotationResult firstRotation = signingKeyService.rotateNow(tenantId);
    String firstRetiredKid = firstRotation.retired().kid();
    assertThat(signingKeyRepository.findByTenantAndKid(tenantId, firstRetiredKid)).isPresent();

    // First retired key expires at BASE + 17d; rotate at BASE + 18d.
    clock.setInstant(BASE.plus(Duration.ofDays(18)));
    SigningKeyRotationResult secondRotation = signingKeyService.rotateNow(tenantId);

    assertThat(signingKeyRepository.findByTenantAndKid(tenantId, firstRetiredKid)).isEmpty();
    assertThat(secondRotation.retired().kid()).isEqualTo(firstRotation.active().kid());
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.RETIRED))
        .hasSize(1);
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(3);
  }

  @Test
  void rotateIfDueSkipsBeforeDueAndRotatesExactlyAtDue() {
    String tenantId = uniqueTenant();
    SigningKeySummary initial = signingKeyService.ensureProvisioned(tenantId);
    Instant dueAt = BASE.plus(ROTATION_INTERVAL);

    clock.setInstant(dueAt.minusSeconds(1));
    assertThat(signingKeyService.rotateIfDue(tenantId)).isEmpty();
    assertThat(signingKeyService.status(tenantId).active().kid()).isEqualTo(initial.active().kid());
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantId, SigningKeyStatus.RETIRED))
        .isEmpty();

    clock.setInstant(dueAt);
    Optional<SigningKeyRotationResult> rotated = signingKeyService.rotateIfDue(tenantId);

    assertThat(rotated).isPresent();
    SigningKeyRotationResult result = rotated.orElseThrow();
    assertThat(result.active().kid()).isEqualTo(initial.next().kid());
    assertThat(result.active().activatedAt()).isEqualTo(dueAt);
    assertThat(result.active().rotationDueAt()).isEqualTo(dueAt.plus(ROTATION_INTERVAL));
    assertThat(result.retired()).isNotNull();
    assertThat(result.retired().kid()).isEqualTo(initial.active().kid());
    assertThat(result.retired().retiredUntil()).isEqualTo(dueAt.plus(GRACE_PERIOD));
    assertThat(result.next().status()).isEqualTo(SigningKeyStatus.NEXT);
    assertThat(signingKeyService.rotateIfDue(tenantId)).isEmpty();
  }

  @Test
  void rotateIfDueRotatesAfterDue() {
    String tenantId = uniqueTenant();
    SigningKeySummary initial = signingKeyService.ensureProvisioned(tenantId);
    Instant afterDue = BASE.plus(ROTATION_INTERVAL).plus(Duration.ofDays(1));
    clock.setInstant(afterDue);

    Optional<SigningKeyRotationResult> rotated = signingKeyService.rotateIfDue(tenantId);

    assertThat(rotated).isPresent();
    SigningKeyRotationResult result = rotated.orElseThrow();
    assertThat(result.active().kid()).isEqualTo(initial.next().kid());
    assertThat(result.active().activatedAt()).isEqualTo(afterDue);
    assertThat(result.retired()).isNotNull();
    assertThat(result.retired().kid()).isEqualTo(initial.active().kid());
    assertThat(result.retired().retiredUntil()).isEqualTo(afterDue.plus(GRACE_PERIOD));
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(3);
  }

  @Test
  void rotateIfDueLazilyProvisionsFreshTenantWithoutRotating() {
    String tenantId = uniqueTenant();

    assertThat(signingKeyService.rotateIfDue(tenantId)).isEmpty();

    SigningKeySummary summary = signingKeyService.status(tenantId);
    assertThat(summary.active().activatedAt()).isEqualTo(BASE);
    assertThat(summary.active().rotationDueAt()).isEqualTo(BASE.plus(ROTATION_INTERVAL));
    assertThat(summary.next().status()).isEqualTo(SigningKeyStatus.NEXT);
    assertThat(summary.retired()).isEmpty();
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(2);
  }

  @Test
  void rotateAllDueRotatesOnlyDueTenants() {
    String dueA = uniqueTenant();
    String dueB = uniqueTenant();
    String notYetDue = uniqueTenant();
    SigningKeySummary summaryA = signingKeyService.ensureProvisioned(dueA);
    SigningKeySummary summaryB = signingKeyService.ensureProvisioned(dueB);
    clock.setInstant(BASE.plus(Duration.ofDays(1)));
    SigningKeySummary summaryNotDue = signingKeyService.ensureProvisioned(notYetDue);
    clock.setInstant(BASE.plus(ROTATION_INTERVAL));

    List<SigningKeyRotationResult> results = signingKeyService.rotateAllDue();

    assertThat(results)
        .extracting(SigningKeyRotationResult::tenantId)
        .containsExactlyInAnyOrder(dueA, dueB);
    SigningKeyRotationResult resultA = results.stream()
        .filter(result -> result.tenantId().equals(dueA))
        .findFirst()
        .orElseThrow();
    assertThat(resultA.active().kid()).isEqualTo(summaryA.next().kid());
    assertThat(resultA.retired().kid()).isEqualTo(summaryA.active().kid());
    SigningKeyRotationResult resultB = results.stream()
        .filter(result -> result.tenantId().equals(dueB))
        .findFirst()
        .orElseThrow();
    assertThat(resultB.active().kid()).isEqualTo(summaryB.next().kid());
    assertThat(resultB.retired().kid()).isEqualTo(summaryB.active().kid());
    assertThat(signingKeyService.status(notYetDue)).isEqualTo(summaryNotDue);
    assertThat(totalRowsForTenant(notYetDue)).isEqualTo(2);
    assertThat(signingKeyService.rotateAllDue()).isEmpty();
  }

  @Test
  void noScheduledRotationMethodsAreDeclared() {
    for (Class<?> type : List.of(SigningKeyService.class, KeysConfig.class)) {
      for (Method method : type.getDeclaredMethods()) {
        assertThat(method.isAnnotationPresent(Scheduled.class))
            .as("%s.%s must not be @Scheduled", type.getSimpleName(), method.getName())
            .isFalse();
      }
    }
  }

  @Test
  void pruneExpiredRemovesOnlyTargetTenantExpiredRetiredKeys() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();
    SigningKey activeA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.ACTIVE, BASE.minusSeconds(10), null);
    SigningKey nextA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.NEXT, null, null);
    SigningKey expiredA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE.minusSeconds(1));
    SigningKey expiringAtNowA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE);
    SigningKey unexpiredA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE.plusSeconds(1));
    SigningKey expiredB = storedKey(
        tenantB, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE.minusSeconds(1));
    signingKeyRepository.insert(activeA);
    signingKeyRepository.insert(nextA);
    signingKeyRepository.insert(expiredA);
    signingKeyRepository.insert(expiringAtNowA);
    signingKeyRepository.insert(unexpiredA);
    signingKeyRepository.insert(expiredB);

    int deleted = signingKeyService.pruneExpired(tenantA);

    assertThat(deleted).isEqualTo(2);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, expiredA.kid())).isEmpty();
    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, expiringAtNowA.kid())).isEmpty();
    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, unexpiredA.kid()))
        .contains(unexpiredA);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, activeA.kid())).contains(activeA);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, nextA.kid())).contains(nextA);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantB, expiredB.kid())).contains(expiredB);
  }

  @Test
  void ensureProvisionedPrunesExpiredRetiredKeysForTargetTenantOnly() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();
    SigningKey expiredA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE.minusSeconds(1));
    SigningKey unexpiredA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE.plusSeconds(1));
    SigningKey expiredB = storedKey(
        tenantB, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE.minusSeconds(1));
    signingKeyRepository.insert(expiredA);
    signingKeyRepository.insert(unexpiredA);
    signingKeyRepository.insert(expiredB);

    SigningKeySummary summary = signingKeyService.ensureProvisioned(tenantA);

    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, expiredA.kid())).isEmpty();
    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, unexpiredA.kid()))
        .contains(unexpiredA);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantB, expiredB.kid())).contains(expiredB);
    assertThat(summary.retired())
        .extracting(SigningKeySummary.KeyInfo::kid)
        .containsExactly(unexpiredA.kid());
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantA, SigningKeyStatus.ACTIVE))
        .hasSize(1);
    assertThat(signingKeyRepository.findByTenantAndStatus(tenantA, SigningKeyStatus.NEXT))
        .hasSize(1);
  }

  @Test
  void publishableKeysReturnsDecryptedActiveNextAndUnexpiredRetiredKeys() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();
    signingKeyService.ensureProvisioned(tenantA);
    SigningKeySummary summaryB = signingKeyService.ensureProvisioned(tenantB);
    clock.setInstant(BASE.plus(Duration.ofDays(1)));
    SigningKeyRotationResult rotation = signingKeyService.rotateNow(tenantA);
    clock.setInstant(BASE.plus(Duration.ofDays(2)));

    List<RSAKey> keys = signingKeyService.publishableKeys(tenantA);

    assertThat(keys).hasSize(3);
    assertThat(keys)
        .extracting(RSAKey::getKeyID)
        .containsExactlyInAnyOrder(
            rotation.active().kid(),
            rotation.retired().kid(),
            rotation.next().kid());
    assertThat(keys).allSatisfy(key -> assertThat(key.isPrivate()).isTrue());
    List<String> expectedOrder = signingKeyRepository
        .findPublishableByTenant(tenantA, clock.instant())
        .stream()
        .map(SigningKey::kid)
        .toList();
    assertThat(keys).extracting(RSAKey::getKeyID).containsExactlyElementsOf(expectedOrder);
    for (RSAKey key : keys) {
      SigningKey stored = signingKeyRepository
          .findByTenantAndKid(tenantA, key.getKeyID())
          .orElseThrow();
      RSAKey storedPublic = RsaSigningKeyGenerator.parseRsaKey(stored.publicJwk());
      assertThat(storedPublic.isPrivate()).isFalse();
      assertThat(key.getModulus()).isEqualTo(storedPublic.getModulus());
    }
    assertThat(keys)
        .extracting(RSAKey::getKeyID)
        .doesNotContain(summaryB.active().kid(), summaryB.next().kid());

    // Rotation occurred at BASE + 1d with 7d grace: retired key expires at BASE + 8d.
    clock.setInstant(BASE.plus(Duration.ofDays(9)));
    List<RSAKey> afterGrace = signingKeyService.publishableKeys(tenantA);

    assertThat(afterGrace)
        .extracting(RSAKey::getKeyID)
        .containsExactlyInAnyOrder(rotation.active().kid(), rotation.next().kid());
    assertThat(afterGrace)
        .extracting(RSAKey::getKeyID)
        .doesNotContain(rotation.retired().kid());
  }

  @Test
  void pruneExpiredAcrossTenantsRemovesOnlyExpiredRetiredKeys() {
    String tenantA = uniqueTenant();
    String tenantB = uniqueTenant();
    String tenantC = uniqueTenant();
    SigningKey expiredA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE.minusSeconds(1));
    SigningKey activeA = storedKey(
        tenantA, uniqueKid(), SigningKeyStatus.ACTIVE, BASE.minusSeconds(10), null);
    SigningKey expiredB = storedKey(
        tenantB, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE);
    SigningKey unexpiredB = storedKey(
        tenantB, uniqueKid(), SigningKeyStatus.RETIRED, BASE.minusSeconds(100), BASE.plusSeconds(1));
    SigningKey activeC = storedKey(
        tenantC, uniqueKid(), SigningKeyStatus.ACTIVE, BASE.minusSeconds(10), null);
    signingKeyRepository.insert(expiredA);
    signingKeyRepository.insert(activeA);
    signingKeyRepository.insert(expiredB);
    signingKeyRepository.insert(unexpiredB);
    signingKeyRepository.insert(activeC);

    int deleted = signingKeyService.pruneExpired();

    assertThat(deleted).isEqualTo(2);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, expiredA.kid())).isEmpty();
    assertThat(signingKeyRepository.findByTenantAndKid(tenantB, expiredB.kid())).isEmpty();
    assertThat(signingKeyRepository.findByTenantAndKid(tenantA, activeA.kid())).contains(activeA);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantB, unexpiredB.kid()))
        .contains(unexpiredB);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantC, activeC.kid())).contains(activeC);
  }

  @Test
  void statusReturnsPublicSafeLifecycleMetadataWithoutMutatingState() {
    String tenantId = uniqueTenant();

    SigningKeySummary fresh = signingKeyService.status(tenantId);

    assertThat(fresh.tenantId()).isEqualTo(tenantId);
    assertThat(fresh.active()).isNull();
    assertThat(fresh.next()).isNull();
    assertThat(fresh.retired()).isEmpty();
    assertThat(totalRowsForTenant(tenantId)).isZero();

    SigningKeySummary initial = signingKeyService.ensureProvisioned(tenantId);

    assertThat(initial.active().status()).isEqualTo(SigningKeyStatus.ACTIVE);
    assertThat(initial.next().status()).isEqualTo(SigningKeyStatus.NEXT);
    assertThat(initial.retired()).isEmpty();
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(2);
    assertThat(initial.toString()).doesNotContain("v1:").doesNotContain("private");
    assertThat(signingKeyService.status(tenantId)).isEqualTo(initial);

    clock.setInstant(BASE.plus(Duration.ofDays(5)));
    SigningKeyRotationResult rotation = signingKeyService.rotateNow(tenantId);
    SigningKeySummary afterRotation = signingKeyService.status(tenantId);

    assertThat(afterRotation.active()).isEqualTo(rotation.active());
    assertThat(afterRotation.next()).isEqualTo(rotation.next());
    assertThat(afterRotation.retired()).containsExactly(rotation.retired());
    assertThat(afterRotation.toString()).doesNotContain("v1:").doesNotContain("private");

    // Retired at BASE + 5d with 7d grace; status hides expired metadata without pruning the row.
    clock.setInstant(BASE.plus(Duration.ofDays(13)));
    SigningKeySummary afterExpiry = signingKeyService.status(tenantId);

    assertThat(afterExpiry.retired()).isEmpty();
    assertThat(signingKeyRepository.findByTenantAndKid(tenantId, rotation.retired().kid()))
        .isPresent();
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(3);

    assertThat(signingKeyService.pruneExpired(tenantId)).isEqualTo(1);
    assertThat(signingKeyRepository.findByTenantAndKid(tenantId, rotation.retired().kid())).isEmpty();
    assertThat(totalRowsForTenant(tenantId)).isEqualTo(2);
  }

  @Test
  void rotationResultValidatesInvariantsAndAllowsNullableRetired() {
    SigningKeySummary.KeyInfo info = new SigningKeySummary.KeyInfo(
        "kid-1", "RS256", SigningKeyStatus.ACTIVE, BASE, BASE, null, BASE.plus(ROTATION_INTERVAL));

    SigningKeyRotationResult result = new SigningKeyRotationResult("tenant-a", info, null, info);

    assertThat(result.retired()).isNull();
    assertThatThrownBy(() -> new SigningKeyRotationResult(" ", info, null, info))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SigningKeyRotationResult(null, info, null, info))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SigningKeyRotationResult("tenant-a", null, null, info))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SigningKeyRotationResult("tenant-a", info, null, null))
        .isInstanceOf(NullPointerException.class);
  }

  private void assertStoredKeyEncryptedAndPublicOnly(SigningKey stored) {
    assertThat(stored.publicJwk()).doesNotContain("\"d\"");
    JsonNode publicNode = OBJECT_MAPPER.readTree(stored.publicJwk());
    for (String privateField : PRIVATE_JWK_FIELDS) {
      assertThat(publicNode.has(privateField))
          .as("public JWK must not contain %s", privateField)
          .isFalse();
    }
    RSAKey publicKey = RsaSigningKeyGenerator.parseRsaKey(stored.publicJwk());
    assertThat(publicKey.isPrivate()).isFalse();
    assertThat(publicKey.getKeyID()).isEqualTo(stored.kid());
    assertThat(stored.privateJwkEncrypted()).startsWith("v1:");
    assertThat(stored.privateJwkEncrypted()).doesNotContain(stored.publicJwk());

    String decryptedPrivateJwk = privateKeyCipher.decrypt(stored.privateJwkEncrypted());
    RSAKey privateKey = RsaSigningKeyGenerator.parseRsaKey(decryptedPrivateJwk);
    assertThat(privateKey.isPrivate()).isTrue();
    assertThat(privateKey.getKeyID()).isEqualTo(stored.kid());
    assertThat(privateKey.getModulus()).isEqualTo(publicKey.getModulus());
  }

  private int totalRowsForTenant(String tenantId) {
    Integer count = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM signing_keys WHERE tenant_id = ?",
        Integer.class,
        tenantId);
    return Objects.requireNonNullElse(count, 0);
  }

  private static String uniqueTenant() {
    return "tenant-" + UUID.randomUUID();
  }

  private static String uniqueKid() {
    return "kid-" + UUID.randomUUID();
  }

  private static SigningKey storedKey(
      String tenantId,
      String kid,
      SigningKeyStatus status,
      Instant activatedAt,
      Instant retiredUntil) {
    return new SigningKey(
        kid,
        tenantId,
        "RS256",
        status,
        "{\"kid\":\"" + kid + "\",\"kty\":\"RSA\"}",
        "v1:encrypted-" + kid,
        BASE,
        activatedAt,
        retiredUntil,
        null);
  }

  /**
   * Test configuration providing a mutable clock for deterministic time control.
   *
   * @author edmaputra
   * @since 0.0.1
   */
  @TestConfiguration
  static class ClockTestConfig {

    @Bean
    @Primary
    MutableClock mutableClock() {
      return new MutableClock(BASE);
    }
  }

  /**
   * Mutable UTC clock used by tests to move time deterministically without sleeps.
   *
   * @author edmaputra
   * @since 0.0.1
   */
  static final class MutableClock extends Clock {

    private final ZoneId zone = ZoneOffset.UTC;

    private volatile Instant instant;

    MutableClock(Instant initial) {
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
