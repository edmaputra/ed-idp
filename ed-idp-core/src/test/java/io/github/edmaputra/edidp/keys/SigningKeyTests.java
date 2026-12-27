package io.github.edmaputra.edidp.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the {@link SigningKey} and {@link SigningKeySummary} domain records.
 *
 * @author edmaputra
 * @since 0.0.1
 */
class SigningKeyTests {

  private static final Instant CREATED_AT = Instant.parse("2026-12-27T10:00:00Z");

  @Test
  void signingKeyRejectsMissingRequiredFields() {
    assertThatThrownBy(() -> key(" ", "tenant-a", "RS256", SigningKeyStatus.ACTIVE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> key("kid-1", null, "RS256", SigningKeyStatus.ACTIVE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> key("kid-1", "tenant-a", " ", SigningKeyStatus.ACTIVE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> key("kid-1", "tenant-a", "RS256", null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SigningKey(
        "kid-1", "tenant-a", "RS256", SigningKeyStatus.ACTIVE, "", "v1:payload", CREATED_AT,
        null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SigningKey(
        "kid-1", "tenant-a", "RS256", SigningKeyStatus.ACTIVE, "{}", " ", CREATED_AT,
        null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SigningKey(
        "kid-1", "tenant-a", "RS256", SigningKeyStatus.ACTIVE, "{}", "v1:payload", null,
        null, null, null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void keyInfoFromMapsMetadataOnly() {
    Instant activatedAt = Instant.parse("2026-12-27T11:00:00Z");
    Instant rotationDueAt = Instant.parse("2027-01-26T11:00:00Z");
    SigningKey key = new SigningKey(
        "kid-1", "tenant-a", "RS256", SigningKeyStatus.ACTIVE, "{}", "v1:secret", CREATED_AT,
        activatedAt, null, rotationDueAt);

    SigningKeySummary.KeyInfo info = SigningKeySummary.KeyInfo.from(key);

    assertThat(info.kid()).isEqualTo("kid-1");
    assertThat(info.algorithm()).isEqualTo("RS256");
    assertThat(info.status()).isEqualTo(SigningKeyStatus.ACTIVE);
    assertThat(info.createdAt()).isEqualTo(CREATED_AT);
    assertThat(info.activatedAt()).isEqualTo(activatedAt);
    assertThat(info.retiredUntil()).isNull();
    assertThat(info.rotationDueAt()).isEqualTo(rotationDueAt);
  }

  @Test
  void summaryCopiesRetiredListDefensively() {
    List<SigningKeySummary.KeyInfo> retired = new ArrayList<>();
    retired.add(info("kid-retired"));

    SigningKeySummary summary = new SigningKeySummary("tenant-a", null, null, retired);
    retired.add(info("kid-extra"));

    assertThat(summary.retired()).containsExactly(info("kid-retired"));
    assertThatThrownBy(() -> summary.retired().add(info("kid-illegal")))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void summaryTreatsNullRetiredListAsEmpty() {
    SigningKeySummary summary = new SigningKeySummary("tenant-a", null, null, null);

    assertThat(summary.retired()).isEmpty();
  }

  @Test
  void summaryRejectsBlankTenantId() {
    assertThatThrownBy(() -> new SigningKeySummary(" ", null, null, List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void keyInfoValidatesRequiredFields() {
    assertThatThrownBy(() -> new SigningKeySummary.KeyInfo(
        " ", "RS256", SigningKeyStatus.NEXT, CREATED_AT, null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SigningKeySummary.KeyInfo(
        "kid-1", " ", SigningKeyStatus.NEXT, CREATED_AT, null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SigningKeySummary.KeyInfo(
        "kid-1", "RS256", null, CREATED_AT, null, null, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SigningKeySummary.KeyInfo(
        "kid-1", "RS256", SigningKeyStatus.NEXT, null, null, null, null))
        .isInstanceOf(NullPointerException.class);
  }

  private static SigningKey key(
      String kid,
      String tenantId,
      String algorithm,
      SigningKeyStatus status) {
    return new SigningKey(
        kid, tenantId, algorithm, status, "{}", "v1:payload", CREATED_AT, null, null, null);
  }

  private static SigningKeySummary.KeyInfo info(String kid) {
    return new SigningKeySummary.KeyInfo(
        kid, "RS256", SigningKeyStatus.RETIRED, CREATED_AT, CREATED_AT, CREATED_AT, null);
  }
}
