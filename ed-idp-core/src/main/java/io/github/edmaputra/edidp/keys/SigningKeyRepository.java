package io.github.edmaputra.edidp.keys;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence port for tenant-scoped signing key records.
 *
 * <p>All key reads and writes filter by {@code tenant_id}. The only exceptions are the
 * scheduler-facing discovery queries {@link #findTenantIdsWithDueActiveKeys(Instant)} and
 * {@link #findTenantIdsWithExpiredRetiredKeys(Instant)}, which span tenants to return identifiers
 * only (never tenant data or key material).
 *
 * @author edmaputra
 * @since 0.0.1
 */
public interface SigningKeyRepository {

  /**
   * Finds all keys for a tenant with the given status.
   *
   * @param tenantId tenant identifier
   * @param status lifecycle status
   * @return matching keys ordered deterministically, empty if none
   */
  List<SigningKey> findByTenantAndStatus(String tenantId, SigningKeyStatus status);

  /**
   * Finds a single key by tenant and key identifier.
   *
   * @param tenantId tenant identifier
   * @param kid key identifier
   * @return matching key if owned by the tenant
   */
  Optional<SigningKey> findByTenantAndKid(String tenantId, String kid);

  /**
   * Finds keys that may currently be published in a tenant's JWKS.
   *
   * <p>Includes {@code ACTIVE}, {@code NEXT}, and {@code RETIRED} keys whose
   * {@code retired_until} is strictly after {@code now}.
   *
   * @param tenantId tenant identifier
   * @param now reference timestamp
   * @return publishable keys for the tenant, empty if none
   */
  List<SigningKey> findPublishableByTenant(String tenantId, Instant now);

  /**
   * Inserts a new signing key row.
   *
   * <p>The {@code lifecycle_slot} is derived as {@code ACTIVE}/{@code NEXT} for live keys and the
   * {@code kid} for {@code RETIRED} keys, enforcing one active and one next key per tenant.
   *
   * @param key key to persist
   */
  void insert(SigningKey key);

  /**
   * Updates a tenant-owned key's lifecycle state.
   *
   * <p>Sets {@code status} to {@code newStatus}, derives {@code lifecycle_slot} from the new
   * status (the {@code kid} for {@code RETIRED}, otherwise the status name), and replaces
   * {@code activated_at}, {@code retired_until}, and {@code rotation_due_at} with the supplied
   * values. Passing {@code null} clears the corresponding timestamp column. Only the row matching
   * {@code tenant_id} and {@code kid} is updated.
   *
   * @param tenantId tenant identifier
   * @param kid key identifier
   * @param newStatus target lifecycle status
   * @param activatedAt new activation timestamp, or {@code null} to clear
   * @param retiredUntil new retirement expiry timestamp, or {@code null} to clear
   * @param rotationDueAt new rotation due timestamp, or {@code null} to clear
   */
  void updateStatus(
      String tenantId,
      String kid,
      SigningKeyStatus newStatus,
      Instant activatedAt,
      Instant retiredUntil,
      Instant rotationDueAt);

  /**
   * Deletes a single key scoped to its owning tenant.
   *
   * @param tenantId tenant identifier
   * @param kid key identifier
   */
  void deleteByTenantAndKid(String tenantId, String kid);

  /**
   * Deletes a tenant's retired keys whose retirement grace period has expired at or before
   * {@code now}.
   *
   * <p>Only removes rows owned by {@code tenantId} with {@code status = RETIRED} and a non-null
   * {@code retired_until <= now}; active, next, unexpired retired, and other tenants' keys are
   * never affected.
   *
   * @param tenantId owning tenant identifier
   * @param now reference timestamp
   * @return number of deleted rows
   */
  int deleteExpiredRetired(String tenantId, Instant now);

  /**
   * Finds distinct tenants that have an {@code ACTIVE} key due for rotation at or before
   * {@code now}.
   *
   * <p>This is the cross-tenant system maintenance query required by spec §4.3 so an external
   * scheduler entry point ({@code rotateAllDue}) can discover work without iterating every
   * tenant. It intentionally spans tenants but returns only tenant identifiers, never key
   * material. Every other repository operation remains strictly tenant-scoped.
   *
   * @param now reference timestamp
   * @return distinct owning tenant identifiers ordered deterministically, empty if none due
   */
  List<String> findTenantIdsWithDueActiveKeys(Instant now);

  /**
   * Finds distinct tenants that have a {@code RETIRED} key whose grace period expired at or
   * before {@code now}.
   *
   * <p>Scheduler-facing discovery query paired with {@link #deleteExpiredRetired(String, Instant)}:
   * it spans tenants but returns only tenant identifiers, never key material. Pruning itself
   * remains tenant-scoped.
   *
   * @param now reference timestamp
   * @return distinct owning tenant identifiers ordered deterministically, empty if none expired
   */
  List<String> findTenantIdsWithExpiredRetiredKeys(Instant now);
}
