package io.github.edmaputra.edidp.keys;

import com.nimbusds.jose.jwk.RSAKey;
import io.github.edmaputra.edidp.audit.AuditEventPort;
import io.github.edmaputra.edidp.audit.SecurityAuditAction;
import io.github.edmaputra.edidp.audit.SecurityAuditEvent;
import io.github.edmaputra.edidp.audit.SecurityAuditStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tenant-scoped signing key lifecycle service: lazy provisioning, rotation, pruning, publication,
 * and status reporting.
 *
 * <p>Operations use programmatic transactions so provisioning and rotation can retry unique-slot
 * conflicts in a fresh transaction. Concurrent callers that collide on {@code (tenant_id,
 * lifecycle_slot)} recover by re-reading the winner's state instead of overwriting it (important
 * for PostgreSQL abort semantics). Plaintext private key material is only ever held transiently
 * for encryption/decryption and is never logged.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@Service
public class SigningKeyService {

  private static final Logger log = LoggerFactory.getLogger(SigningKeyService.class);

  private static final Pattern TENANT_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+$");

  private static final int MAX_ATTEMPTS = 5;

  private final SigningKeyRepository repository;

  private final PrivateKeyCipher privateKeyCipher;

  private final SigningKeyProperties properties;

  private final Clock clock;

  private final AuditEventPort auditEventPort;

  private final TransactionTemplate transactionTemplate;

  private final TransactionTemplate readOnlyTransactionTemplate;

  public SigningKeyService(
      SigningKeyRepository repository,
      PrivateKeyCipher privateKeyCipher,
      SigningKeyProperties properties,
      Clock clock,
      AuditEventPort auditEventPort,
      PlatformTransactionManager transactionManager) {
    this.repository = Objects.requireNonNull(repository, "repository must not be null");
    this.privateKeyCipher =
        Objects.requireNonNull(privateKeyCipher, "privateKeyCipher must not be null");
    this.properties = Objects.requireNonNull(properties, "properties must not be null");
    this.clock = Objects.requireNonNull(clock, "clock must not be null");
    this.auditEventPort = Objects.requireNonNull(auditEventPort, "auditEventPort must not be null");
    Objects.requireNonNull(transactionManager, "transactionManager must not be null");
    this.transactionTemplate = new TransactionTemplate(transactionManager);
    this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transactionTemplate.setName("signingKeyWriteTransaction");
    this.readOnlyTransactionTemplate = new TransactionTemplate(transactionManager);
    this.readOnlyTransactionTemplate.setPropagationBehavior(
        TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.readOnlyTransactionTemplate.setReadOnly(true);
    this.readOnlyTransactionTemplate.setName("signingKeyReadTransaction");
  }

  /**
   * Prunes expired retired keys and ensures the tenant has exactly one {@code ACTIVE} and one
   * {@code NEXT} signing key. Idempotent and race-safe.
   *
   * @param tenantId explicit tenant identifier
   * @return public-safe summary of the tenant's lifecycle keys
   * @throws IllegalArgumentException if {@code tenantId} is null, blank, or invalid
   */
  public SigningKeySummary ensureProvisioned(String tenantId) {
    validateTenantId(tenantId);
    ProvisioningOutcome outcome = executeWithRetry(
        "ensureProvisioned",
        tenantId,
        () -> provisionInTransaction(tenantId, clock.instant()));
    logProvisioning(tenantId, outcome);
    if (outcome.activeCreated() || outcome.nextCreated()) {
      recordProvisionAudit(tenantId, outcome);
    }
    return outcome.summary();
  }

  /**
   * Rotates a tenant's signing keys immediately: promotes the existing {@code NEXT} key to
   * {@code ACTIVE} (or generates a new active key), retires the previous {@code ACTIVE} key for
   * the configured grace period, and generates a fresh {@code NEXT} key.
   *
   * @param tenantId explicit tenant identifier
   * @return metadata for the new active, retired (nullable), and next keys
   * @throws IllegalArgumentException if {@code tenantId} is null, blank, or invalid
   */
  public SigningKeyRotationResult rotateNow(String tenantId) {
    validateTenantId(tenantId);
    Optional<String> initialActiveKid = currentActiveKid(tenantId);
    DataIntegrityViolationException lastConflict = null;
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      final int currentAttempt = attempt;
      try {
        RotationOutcome outcome = transactionTemplate.execute(status -> {
          Instant now = clock.instant();
          int pruned = repository.deleteExpiredRetired(tenantId, now);
          Optional<SigningKey> active = findFirst(tenantId, SigningKeyStatus.ACTIVE);
          Optional<SigningKey> next = findFirst(tenantId, SigningKeyStatus.NEXT);
          if (currentAttempt > 1 && activeChanged(initialActiveKid, active)) {
            return new RotationOutcome(
                currentStateResult(tenantId, initialActiveKid, active, next),
                pruned);
          }
          return new RotationOutcome(
              rotateInTransaction(tenantId, now, active, next),
              pruned);
        });
        SigningKeyRotationResult result =
            Objects.requireNonNull(outcome, "Rotation transaction returned null").result();
        logPruned(tenantId, outcome.prunedCount());
        logRotation(tenantId, result);
        recordRotationAudit(result);
        return result;
      } catch (DataIntegrityViolationException conflict) {
        lastConflict = conflict;
        log.debug(
            "Signing key rotateNow lifecycle slot conflict tenantId={} attempt={}/{}; retrying",
            tenantId,
            attempt,
            MAX_ATTEMPTS);
      }
    }
    throw new IllegalStateException(
        "Failed to rotateNow signing keys for tenantId=" + tenantId
            + " after " + MAX_ATTEMPTS + " attempts",
        lastConflict);
  }

  /**
   * Rotates the tenant's keys only when the active key's {@code rotation_due_at} is at or before
   * {@code now}. Lazily provisions the tenant when no active key exists yet.
   *
   * @param tenantId explicit tenant identifier
   * @return rotation result if rotated, empty when not due
   * @throws IllegalArgumentException if {@code tenantId} is null, blank, or invalid
   */
  public Optional<SigningKeyRotationResult> rotateIfDue(String tenantId) {
    validateTenantId(tenantId);
    DueRotationOutcome outcome = executeWithRetry("rotateIfDue", tenantId, () -> {
      Instant now = clock.instant();
      ProvisioningOutcome provisioning = provisionInTransaction(tenantId, now);
      if (!isRotationDue(provisioning.active(), now)) {
        return new DueRotationOutcome(Optional.empty(), provisioning);
      }
      SigningKeyRotationResult result = rotateInTransaction(
          tenantId,
          now,
          Optional.of(provisioning.active()),
          Optional.of(provisioning.next()));
      return new DueRotationOutcome(Optional.of(result), provisioning);
    });
    logProvisioning(tenantId, outcome.provisioning());
    if (outcome.provisioning().activeCreated() || outcome.provisioning().nextCreated()) {
      recordProvisionAudit(tenantId, outcome.provisioning());
    }
    outcome.result().ifPresent(result -> {
      logRotation(tenantId, result);
      recordRotationAudit(result);
    });
    return outcome.result();
  }

  /**
   * Rotates every tenant whose active key is due for rotation at or before {@code now}.
   *
   * <p>This is the scheduler-facing entry point; no in-process scheduler invokes it
   * automatically. Each tenant rotation runs in its own transaction and is race-safe.
   *
   * @return rotation results for tenants actually rotated, ordered by tenant identifier
   */
  public List<SigningKeyRotationResult> rotateAllDue() {
    Instant now = clock.instant();
    List<String> dueTenantIds = readOnlyTransactionTemplate.execute(
        status -> repository.findTenantIdsWithDueActiveKeys(now));
    if (dueTenantIds == null || dueTenantIds.isEmpty()) {
      return List.of();
    }
    List<SigningKeyRotationResult> results = new ArrayList<>();
    for (String tenantId : dueTenantIds) {
      rotateIfDue(tenantId).ifPresent(results::add);
    }
    return List.copyOf(results);
  }

  /**
   * Deletes the tenant's retired keys whose grace period has expired at or before {@code now}.
   *
   * @param tenantId explicit tenant identifier
   * @return number of deleted keys
   * @throws IllegalArgumentException if {@code tenantId} is null, blank, or invalid
   */
  public int pruneExpired(String tenantId) {
    validateTenantId(tenantId);
    Integer deleted = transactionTemplate.execute(
        status -> repository.deleteExpiredRetired(tenantId, clock.instant()));
    int count = deleted == null ? 0 : deleted;
    logPruned(tenantId, count);
    return count;
  }

  /**
   * Deletes expired retired keys across all tenants that have any, for a future external
   * scheduler entry point. Discovers tenant identifiers first (system query returning identifiers
   * only), then prunes each tenant inside its own tenant-scoped transaction.
   *
   * @return total number of deleted keys
   */
  public int pruneExpired() {
    Instant now = clock.instant();
    List<String> tenantIds = readOnlyTransactionTemplate.execute(
        status -> repository.findTenantIdsWithExpiredRetiredKeys(now));
    if (tenantIds == null || tenantIds.isEmpty()) {
      return 0;
    }
    int totalDeleted = 0;
    for (String tenantId : tenantIds) {
      Integer deleted = transactionTemplate.execute(
          status -> repository.deleteExpiredRetired(tenantId, now));
      int count = deleted == null ? 0 : deleted;
      logPruned(tenantId, count);
      totalDeleted += count;
    }
    return totalDeleted;
  }

  /**
   * Returns decrypted, tenant-scoped RSA signing keys that may currently be published:
   * {@code ACTIVE}, {@code NEXT}, and {@code RETIRED} keys whose grace period has not expired.
   *
   * <p>Callers that expose public JWKS must strip private fields via
   * {@link RSAKey#toPublicJWK()}; private key material is never logged here.
   *
   * @param tenantId explicit tenant identifier
   * @return publishable RSA keys in deterministic repository order, empty if none
   * @throws IllegalArgumentException if {@code tenantId} is null, blank, or invalid
   */
  public List<RSAKey> publishableKeys(String tenantId) {
    validateTenantId(tenantId);
    Instant now = clock.instant();
    List<SigningKey> keys = readOnlyTransactionTemplate.execute(
        status -> repository.findPublishableByTenant(tenantId, now));
    if (keys == null || keys.isEmpty()) {
      return List.of();
    }
    List<RSAKey> result = new ArrayList<>(keys.size());
    for (SigningKey key : keys) {
      String privateJwk = privateKeyCipher.decrypt(key.privateJwkEncrypted());
      result.add(RsaSigningKeyGenerator.parseRsaKey(privateJwk));
    }
    return List.copyOf(result);
  }

  /**
   * Returns the tenant's public-safe signing key summary without mutating stored keys. Retired
   * metadata includes only keys still inside their grace period; expired rows remain until pruned
   * by provisioning, rotation, or {@link #pruneExpired()}.
   *
   * @param tenantId explicit tenant identifier
   * @return summary containing active, next, and unexpired retired metadata only
   * @throws IllegalArgumentException if {@code tenantId} is null, blank, or invalid
   */
  public SigningKeySummary status(String tenantId) {
    validateTenantId(tenantId);
    Instant now = clock.instant();
    SigningKeySummary summary = readOnlyTransactionTemplate.execute(status -> {
      SigningKey active = findFirst(tenantId, SigningKeyStatus.ACTIVE).orElse(null);
      SigningKey next = findFirst(tenantId, SigningKeyStatus.NEXT).orElse(null);
      List<SigningKeySummary.KeyInfo> retired = repository
          .findByTenantAndStatus(tenantId, SigningKeyStatus.RETIRED)
          .stream()
          .filter(key -> key.retiredUntil() != null && key.retiredUntil().isAfter(now))
          .map(SigningKeySummary.KeyInfo::from)
          .toList();
      return new SigningKeySummary(
          tenantId,
          active == null ? null : SigningKeySummary.KeyInfo.from(active),
          next == null ? null : SigningKeySummary.KeyInfo.from(next),
          retired);
    });
    return Objects.requireNonNull(summary, "Status transaction returned null");
  }

  private ProvisioningOutcome provisionInTransaction(String tenantId, Instant now) {
    int pruned = repository.deleteExpiredRetired(tenantId, now);
    List<SigningKey> activeKeys = repository.findByTenantAndStatus(tenantId, SigningKeyStatus.ACTIVE);
    List<SigningKey> nextKeys = repository.findByTenantAndStatus(tenantId, SigningKeyStatus.NEXT);

    SigningKey active;
    boolean activeCreated = false;
    if (activeKeys.isEmpty()) {
      active = generateKey(tenantId, SigningKeyStatus.ACTIVE, now);
      activeCreated = true;
    } else {
      active = activeKeys.getFirst();
    }

    SigningKey next;
    boolean nextCreated = false;
    if (nextKeys.isEmpty()) {
      next = generateKey(tenantId, SigningKeyStatus.NEXT, now);
      nextCreated = true;
    } else {
      next = nextKeys.getFirst();
    }

    // Inserts happen after key generation so write locks are held only briefly.
    if (activeCreated) {
      repository.insert(active);
    }
    if (nextCreated) {
      repository.insert(next);
    }

    SigningKeySummary summary = new SigningKeySummary(
        tenantId,
        SigningKeySummary.KeyInfo.from(active),
        SigningKeySummary.KeyInfo.from(next),
        retiredKeyInfos(tenantId));
    return new ProvisioningOutcome(active, next, summary, activeCreated, nextCreated, pruned);
  }

  private SigningKeyRotationResult rotateInTransaction(
      String tenantId,
      Instant now,
      Optional<SigningKey> active,
      Optional<SigningKey> next) {
    SigningKey freshNext = generateKey(tenantId, SigningKeyStatus.NEXT, now);
    SigningKey generatedActive = next.isEmpty()
        ? generateKey(tenantId, SigningKeyStatus.ACTIVE, now)
        : null;

    SigningKeySummary.KeyInfo retiredInfo = active
        .map(previous -> SigningKeySummary.KeyInfo.from(transition(
            tenantId,
            previous.kid(),
            SigningKeyStatus.RETIRED,
            previous.activatedAt(),
            now.plus(properties.gracePeriod()),
            null)))
        .orElse(null);

    SigningKeySummary.KeyInfo activeInfo;
    if (next.isPresent()) {
      SigningKey promoted = next.get();
      activeInfo = SigningKeySummary.KeyInfo.from(transition(
          tenantId,
          promoted.kid(),
          SigningKeyStatus.ACTIVE,
          now,
          null,
          now.plus(properties.rotationInterval())));
    } else {
      repository.insert(generatedActive);
      activeInfo = SigningKeySummary.KeyInfo.from(generatedActive);
    }

    repository.insert(freshNext);
    return new SigningKeyRotationResult(
        tenantId, activeInfo, retiredInfo, SigningKeySummary.KeyInfo.from(freshNext));
  }

  private SigningKey transition(
      String tenantId,
      String kid,
      SigningKeyStatus newStatus,
      Instant activatedAt,
      Instant retiredUntil,
      Instant rotationDueAt) {
    repository.updateStatus(tenantId, kid, newStatus, activatedAt, retiredUntil, rotationDueAt);
    return repository.findByTenantAndKid(tenantId, kid)
        .orElseThrow(() -> new IllegalStateException(
            "Signing key " + kid + " not found after update for tenantId=" + tenantId));
  }

  private SigningKeyRotationResult currentStateResult(
      String tenantId,
      Optional<String> previousActiveKid,
      Optional<SigningKey> active,
      Optional<SigningKey> next) {
    SigningKey activeKey = active.orElseThrow(() -> new IllegalStateException(
        "Signing key rotation winner has no active key for tenantId=" + tenantId));
    SigningKey nextKey = next.orElseThrow(() -> new IllegalStateException(
        "Signing key rotation winner has no next key for tenantId=" + tenantId));
    SigningKeySummary.KeyInfo retiredInfo = previousActiveKid
        .flatMap(kid -> repository.findByTenantAndKid(tenantId, kid))
        .filter(key -> key.status() == SigningKeyStatus.RETIRED)
        .map(SigningKeySummary.KeyInfo::from)
        .orElse(null);
    return new SigningKeyRotationResult(
        tenantId,
        SigningKeySummary.KeyInfo.from(activeKey),
        retiredInfo,
        SigningKeySummary.KeyInfo.from(nextKey));
  }

  private Optional<String> currentActiveKid(String tenantId) {
    return readOnlyTransactionTemplate.execute(
        status -> findFirst(tenantId, SigningKeyStatus.ACTIVE).map(SigningKey::kid));
  }

  private static boolean activeChanged(
      Optional<String> initialActiveKid,
      Optional<SigningKey> currentActive) {
    return !Objects.equals(
        initialActiveKid.orElse(null),
        currentActive.map(SigningKey::kid).orElse(null));
  }

  private SigningKey generateKey(String tenantId, SigningKeyStatus status, Instant now) {
    RSAKey rsaKey = RsaSigningKeyGenerator.generateRsaKey();
    String publicJwk = RsaSigningKeyGenerator.toPublicJwkJson(rsaKey);
    String privateJwk = RsaSigningKeyGenerator.toPrivateJwkJson(rsaKey);
    String encryptedPrivateJwk = privateKeyCipher.encrypt(privateJwk);
    Instant activatedAt = status == SigningKeyStatus.ACTIVE ? now : null;
    Instant rotationDueAt = status == SigningKeyStatus.ACTIVE
        ? now.plus(properties.rotationInterval())
        : null;
    return new SigningKey(
        rsaKey.getKeyID(),
        tenantId,
        properties.algorithm(),
        status,
        publicJwk,
        encryptedPrivateJwk,
        now,
        activatedAt,
        null,
        rotationDueAt);
  }

  private Optional<SigningKey> findFirst(String tenantId, SigningKeyStatus status) {
    List<SigningKey> keys = repository.findByTenantAndStatus(tenantId, status);
    return keys.isEmpty() ? Optional.empty() : Optional.of(keys.getFirst());
  }

  private List<SigningKeySummary.KeyInfo> retiredKeyInfos(String tenantId) {
    return repository.findByTenantAndStatus(tenantId, SigningKeyStatus.RETIRED).stream()
        .map(SigningKeySummary.KeyInfo::from)
        .toList();
  }

  private <T> T executeWithRetry(String operation, String tenantId, Supplier<T> callback) {
    DataIntegrityViolationException lastConflict = null;
    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      try {
        T result = transactionTemplate.execute(status -> callback.get());
        return Objects.requireNonNull(result, "Transaction callback returned null");
      } catch (DataIntegrityViolationException conflict) {
        lastConflict = conflict;
        log.debug(
            "Signing key {} lifecycle slot conflict tenantId={} attempt={}/{}; retrying",
            operation,
            tenantId,
            attempt,
            MAX_ATTEMPTS);
      }
    }
    throw new IllegalStateException(
        "Failed to " + operation + " signing keys for tenantId=" + tenantId
            + " after " + MAX_ATTEMPTS + " attempts",
        lastConflict);
  }

  private void recordProvisionAudit(String tenantId, ProvisioningOutcome outcome) {
    SecurityAuditEvent event = SecurityAuditEvent.builder()
        .action(SecurityAuditAction.KEY_PROVISIONED)
        .status(SecurityAuditStatus.SUCCESS)
        .tenantId(tenantId)
        .principal(resolveActor())
        .detail("activeKid", outcome.active().kid())
        .detail("nextKid", outcome.next().kid())
        .detail("activeCreated", outcome.activeCreated())
        .detail("nextCreated", outcome.nextCreated())
        .build();
    auditEventPort.record(event);
  }

  private void recordRotationAudit(SigningKeyRotationResult result) {
    var builder = SecurityAuditEvent.builder()
        .action(SecurityAuditAction.KEY_ROTATED)
        .status(SecurityAuditStatus.SUCCESS)
        .tenantId(result.tenantId())
        .principal(resolveActor())
        .detail("activeKid", result.active().kid())
        .detail("nextKid", result.next().kid());
    if (result.retired() != null) {
      builder.detail("retiredKid", result.retired().kid());
    }
    auditEventPort.record(builder.build());
  }

  private static String resolveActor() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null
        && authentication.isAuthenticated()
        && authentication.getName() != null
        && !authentication.getName().isBlank()) {
      return authentication.getName();
    }
    return "system";
  }

  private void logProvisioning(String tenantId, ProvisioningOutcome outcome) {
    if (outcome.activeCreated() && outcome.nextCreated()) {
      log.info(
          "Provisioned signing keys tenantId={} activeKid={} nextKid={}",
          tenantId,
          outcome.active().kid(),
          outcome.next().kid());
    } else if (outcome.activeCreated()) {
      log.info(
          "Provisioned active signing key tenantId={} kid={}",
          tenantId,
          outcome.active().kid());
    } else if (outcome.nextCreated()) {
      log.info(
          "Provisioned next signing key tenantId={} kid={}",
          tenantId,
          outcome.next().kid());
    }
    logPruned(tenantId, outcome.prunedCount());
  }

  private void logRotation(String tenantId, SigningKeyRotationResult result) {
    String retiredKid = result.retired() == null ? "none" : result.retired().kid();
    log.info(
        "Rotated signing key tenantId={} activeKid={} retiredKid={} nextKid={}",
        tenantId,
        result.active().kid(),
        retiredKid,
        result.next().kid());
  }

  private void logPruned(String tenantId, int prunedCount) {
    if (prunedCount > 0) {
      log.debug(
          "Pruned expired retired signing keys tenantId={} count={}",
          tenantId,
          prunedCount);
    }
  }

  private static boolean isRotationDue(SigningKey active, Instant now) {
    Instant dueAt = active.rotationDueAt();
    return dueAt != null && !now.isBefore(dueAt);
  }

  private static void validateTenantId(String tenantId) {
    if (tenantId == null || tenantId.isBlank()
        || !TENANT_ID_PATTERN.matcher(tenantId).matches()) {
      throw new IllegalArgumentException(
          "tenantId must be non-blank and match ^[A-Za-z0-9_-]+$");
    }
  }

  /**
   * Snapshot of provisioning outcome for one transaction attempt.
   *
   * @param active ensured active key
   * @param next ensured next key
   * @param summary public-safe summary including retired keys
   * @param activeCreated whether this attempt inserted a new active key
   * @param nextCreated whether this attempt inserted a new next key
   * @param prunedCount number of expired retired keys deleted
   *
   * @author edmaputra
   * @since 0.0.1
   */
  private record ProvisioningOutcome(
      SigningKey active,
      SigningKey next,
      SigningKeySummary summary,
      boolean activeCreated,
      boolean nextCreated,
      int prunedCount) {
  }

  /**
   * Outcome of an immediate rotation transaction attempt.
   *
   * @param result rotation result
   * @param prunedCount number of expired retired keys deleted
   *
   * @author edmaputra
   * @since 0.0.1
   */
  private record RotationOutcome(SigningKeyRotationResult result, int prunedCount) {
  }

  /**
   * Outcome of a due-check rotation transaction attempt.
   *
   * @param result rotation result when due, otherwise empty
   * @param provisioning provisioning outcome for logging
   *
   * @author edmaputra
   * @since 0.0.1
   */
  private record DueRotationOutcome(
      Optional<SigningKeyRotationResult> result, ProvisioningOutcome provisioning) {
  }
}
