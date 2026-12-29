package io.github.edmaputra.edidp.keys;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC adapter persisting signing keys in the {@code signing_keys} table.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@Repository
public class JdbcSigningKeyRepository implements SigningKeyRepository {

  private static final String KEY_COLUMNS = """
      kid, tenant_id, algorithm, status, public_jwk, private_jwk_encrypted,
      created_at, activated_at, retired_until, rotation_due_at
      """;

  private static final RowMapper<SigningKey> ROW_MAPPER = (rs, rowNum) -> mapRow(rs);

  private final JdbcTemplate jdbcTemplate;

  public JdbcSigningKeyRepository(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate =
        Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
  }

  @Override
  public List<SigningKey> findByTenantAndStatus(String tenantId, SigningKeyStatus status) {
    Objects.requireNonNull(tenantId, "tenantId must not be null");
    Objects.requireNonNull(status, "status must not be null");
    List<SigningKey> keys = jdbcTemplate.query(
        "SELECT " + KEY_COLUMNS + """
        FROM signing_keys
        WHERE tenant_id = ? AND status = ?
        ORDER BY created_at ASC, kid ASC
        """, ROW_MAPPER, tenantId, status.name());
    return List.copyOf(keys);
  }

  @Override
  public Optional<SigningKey> findByTenantAndKid(String tenantId, String kid) {
    Objects.requireNonNull(tenantId, "tenantId must not be null");
    Objects.requireNonNull(kid, "kid must not be null");
    List<SigningKey> keys = jdbcTemplate.query(
        "SELECT " + KEY_COLUMNS + """
        FROM signing_keys
        WHERE tenant_id = ? AND kid = ?
        """, ROW_MAPPER, tenantId, kid);
    return keys.stream().findFirst();
  }

  @Override
  public List<SigningKey> findPublishableByTenant(String tenantId, Instant now) {
    Objects.requireNonNull(tenantId, "tenantId must not be null");
    Objects.requireNonNull(now, "now must not be null");
    List<SigningKey> keys = jdbcTemplate.query(
        "SELECT " + KEY_COLUMNS + """
        FROM signing_keys
        WHERE tenant_id = ?
          AND (status IN (?, ?) OR (status = ? AND retired_until > ?))
        ORDER BY created_at ASC, kid ASC
        """, ps -> {
          ps.setString(1, tenantId);
          ps.setString(2, SigningKeyStatus.ACTIVE.name());
          ps.setString(3, SigningKeyStatus.NEXT.name());
          ps.setString(4, SigningKeyStatus.RETIRED.name());
          setInstant(ps, 5, now);
        }, ROW_MAPPER);
    return List.copyOf(keys);
  }

  @Override
  public void insert(SigningKey key) {
    Objects.requireNonNull(key, "key must not be null");
    String lifecycleSlot = lifecycleSlotFor(key.status(), key.kid());
    jdbcTemplate.update("""
        INSERT INTO signing_keys (
          kid, tenant_id, algorithm, status, lifecycle_slot, public_jwk,
          private_jwk_encrypted, created_at, activated_at, retired_until, rotation_due_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """, ps -> {
          ps.setString(1, key.kid());
          ps.setString(2, key.tenantId());
          ps.setString(3, key.algorithm());
          ps.setString(4, key.status().name());
          ps.setString(5, lifecycleSlot);
          ps.setString(6, key.publicJwk());
          ps.setString(7, key.privateJwkEncrypted());
          setInstant(ps, 8, key.createdAt());
          setInstant(ps, 9, key.activatedAt());
          setInstant(ps, 10, key.retiredUntil());
          setInstant(ps, 11, key.rotationDueAt());
        });
  }

  @Override
  public void updateStatus(
      String tenantId,
      String kid,
      SigningKeyStatus newStatus,
      Instant activatedAt,
      Instant retiredUntil,
      Instant rotationDueAt) {
    Objects.requireNonNull(tenantId, "tenantId must not be null");
    Objects.requireNonNull(kid, "kid must not be null");
    Objects.requireNonNull(newStatus, "newStatus must not be null");
    String lifecycleSlot = lifecycleSlotFor(newStatus, kid);
    jdbcTemplate.update("""
        UPDATE signing_keys
        SET status = ?, lifecycle_slot = ?, activated_at = ?, retired_until = ?, rotation_due_at = ?
        WHERE tenant_id = ? AND kid = ?
        """, ps -> {
          ps.setString(1, newStatus.name());
          ps.setString(2, lifecycleSlot);
          setInstant(ps, 3, activatedAt);
          setInstant(ps, 4, retiredUntil);
          setInstant(ps, 5, rotationDueAt);
          ps.setString(6, tenantId);
          ps.setString(7, kid);
        });
  }

  @Override
  public void deleteByTenantAndKid(String tenantId, String kid) {
    Objects.requireNonNull(tenantId, "tenantId must not be null");
    Objects.requireNonNull(kid, "kid must not be null");
    jdbcTemplate.update(
        "DELETE FROM signing_keys WHERE tenant_id = ? AND kid = ?",
        tenantId,
        kid);
  }

  @Override
  public int deleteExpiredRetired(String tenantId, Instant now) {
    Objects.requireNonNull(tenantId, "tenantId must not be null");
    Objects.requireNonNull(now, "now must not be null");
    return jdbcTemplate.update("""
        DELETE FROM signing_keys
        WHERE tenant_id = ? AND status = ? AND retired_until IS NOT NULL AND retired_until <= ?
        """, ps -> {
          ps.setString(1, tenantId);
          ps.setString(2, SigningKeyStatus.RETIRED.name());
          setInstant(ps, 3, now);
        });
  }

  @Override
  public List<String> findTenantIdsWithDueActiveKeys(Instant now) {
    Objects.requireNonNull(now, "now must not be null");
    List<String> tenantIds = jdbcTemplate.query("""
        SELECT DISTINCT tenant_id
        FROM signing_keys
        WHERE status = ? AND rotation_due_at IS NOT NULL AND rotation_due_at <= ?
        ORDER BY tenant_id ASC
        """, ps -> {
          ps.setString(1, SigningKeyStatus.ACTIVE.name());
          setInstant(ps, 2, now);
        }, (rs, rowNum) -> rs.getString("tenant_id"));
    return List.copyOf(tenantIds);
  }

  @Override
  public List<String> findTenantIdsWithExpiredRetiredKeys(Instant now) {
    Objects.requireNonNull(now, "now must not be null");
    List<String> tenantIds = jdbcTemplate.query("""
        SELECT DISTINCT tenant_id
        FROM signing_keys
        WHERE status = ? AND retired_until IS NOT NULL AND retired_until <= ?
        ORDER BY tenant_id ASC
        """, ps -> {
          ps.setString(1, SigningKeyStatus.RETIRED.name());
          setInstant(ps, 2, now);
        }, (rs, rowNum) -> rs.getString("tenant_id"));
    return List.copyOf(tenantIds);
  }

  private static String lifecycleSlotFor(SigningKeyStatus status, String kid) {
    return status == SigningKeyStatus.RETIRED ? kid : status.name();
  }

  private static SigningKey mapRow(ResultSet rs) throws SQLException {
    return new SigningKey(
        rs.getString("kid"),
        rs.getString("tenant_id"),
        rs.getString("algorithm"),
        SigningKeyStatus.valueOf(rs.getString("status")),
        rs.getString("public_jwk"),
        rs.getString("private_jwk_encrypted"),
        readInstant(rs, "created_at"),
        readInstant(rs, "activated_at"),
        readInstant(rs, "retired_until"),
        readInstant(rs, "rotation_due_at"));
  }

  private static Instant readInstant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }

  private static void setInstant(PreparedStatement ps, int index, Instant instant)
      throws SQLException {
    if (instant == null) {
      ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
    } else {
      ps.setObject(index, OffsetDateTime.ofInstant(instant, ZoneOffset.UTC));
    }
  }
}
