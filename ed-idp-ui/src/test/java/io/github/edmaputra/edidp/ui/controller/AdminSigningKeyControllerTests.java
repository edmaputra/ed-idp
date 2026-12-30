package io.github.edmaputra.edidp.ui.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

import io.github.edmaputra.edidp.audit.AuditEventRepository;
import io.github.edmaputra.edidp.audit.SecurityAuditAction;
import io.github.edmaputra.edidp.audit.SecurityAuditEvent;
import io.github.edmaputra.edidp.keys.SigningKeyService;
import io.github.edmaputra.edidp.keys.SigningKeySummary;
import io.github.edmaputra.edidp.ui.UiApplication;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests for {@link AdminSigningKeyController} covering admin authorization, CSRF,
 * public-only responses, rotation, and audit events.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@SpringBootTest(
    classes = UiApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = {
        "edidp.ui.enabled=true",
        "edidp.seeding.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:authdb_admin_signing_keys;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
    }
)
class AdminSigningKeyControllerTests {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private static final List<String> PRIVATE_JWK_FIELDS =
      List.of("d", "p", "q", "dp", "dq", "qi");

  private final WebApplicationContext context;

  private final SigningKeyService signingKeyService;

  private final AuditEventRepository auditEventRepository;

  private final JdbcTemplate jdbcTemplate;

  private MockMvc mockMvc;

  @Autowired
  AdminSigningKeyControllerTests(
      WebApplicationContext context,
      SigningKeyService signingKeyService,
      AuditEventRepository auditEventRepository,
      JdbcTemplate jdbcTemplate) {
    this.context = context;
    this.signingKeyService = signingKeyService;
    this.auditEventRepository = auditEventRepository;
    this.jdbcTemplate = jdbcTemplate;
  }

  @BeforeEach
  void setUp() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context)
        .apply(springSecurity())
        .build();
    jdbcTemplate.update("DELETE FROM signing_keys");
    auditEventRepository.clear();
  }

  @Test
  void getStatusAsAdminReturnsPublicSummary() throws Exception {
    String tenantId = uniqueTenant();
    SigningKeySummary provisioned = signingKeyService.ensureProvisioned(tenantId);

    MvcResult result = mockMvc.perform(get(signingKeysPath(tenantId))
            .with(user("admin").roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.tenantId").value(tenantId))
        .andExpect(jsonPath("$.active.kid").value(provisioned.active().kid()))
        .andExpect(jsonPath("$.active.algorithm").value("RS256"))
        .andExpect(jsonPath("$.active.status").value("ACTIVE"))
        .andExpect(jsonPath("$.active.createdAt").isNotEmpty())
        .andExpect(jsonPath("$.active.activatedAt").isNotEmpty())
        .andExpect(jsonPath("$.active.rotationDueAt").isNotEmpty())
        .andExpect(jsonPath("$.next.kid").value(provisioned.next().kid()))
        .andExpect(jsonPath("$.next.algorithm").value("RS256"))
        .andExpect(jsonPath("$.next.status").value("NEXT"))
        .andExpect(jsonPath("$.next.createdAt").isNotEmpty())
        .andExpect(jsonPath("$.retired").isEmpty())
        .andReturn();

    assertNoPrivateJwkFields(result.getResponse().getContentAsString());
  }

  @Test
  void getStatusDoesNotProvisionUnprovisionedTenant() throws Exception {
    String tenantId = uniqueTenant();

    mockMvc.perform(get(signingKeysPath(tenantId))
            .with(user("admin").roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tenantId").value(tenantId))
        .andExpect(jsonPath("$.retired").isEmpty());

    Integer count = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM signing_keys WHERE tenant_id = ?",
        Integer.class,
        tenantId);
    assertThat(count).isZero();
  }

  @Test
  void postRotateAsAdminRotatesKeysUpdatesStatusAndAudits() throws Exception {
    String tenantId = uniqueTenant();
    SigningKeySummary initial = signingKeyService.ensureProvisioned(tenantId);

    MvcResult rotateResult = mockMvc.perform(post(signingKeysPath(tenantId) + "/rotate")
            .with(user("admin").roles("ADMIN"))
            .with(csrf()))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.tenantId").value(tenantId))
        .andExpect(jsonPath("$.active.kid").isNotEmpty())
        .andExpect(jsonPath("$.active.algorithm").value("RS256"))
        .andExpect(jsonPath("$.active.status").value("ACTIVE"))
        .andExpect(jsonPath("$.active.createdAt").isNotEmpty())
        .andExpect(jsonPath("$.active.activatedAt").isNotEmpty())
        .andExpect(jsonPath("$.active.rotationDueAt").isNotEmpty())
        .andExpect(jsonPath("$.retired.kid").value(initial.active().kid()))
        .andExpect(jsonPath("$.retired.algorithm").value("RS256"))
        .andExpect(jsonPath("$.retired.status").value("RETIRED"))
        .andExpect(jsonPath("$.retired.retiredUntil").isNotEmpty())
        .andExpect(jsonPath("$.next.kid").isNotEmpty())
        .andExpect(jsonPath("$.next.algorithm").value("RS256"))
        .andExpect(jsonPath("$.next.status").value("NEXT"))
        .andExpect(jsonPath("$.next.createdAt").isNotEmpty())
        .andReturn();

    String rotateBody = rotateResult.getResponse().getContentAsString();
    assertNoPrivateJwkFields(rotateBody);
    JsonNode rotateJson = OBJECT_MAPPER.readTree(rotateBody);
    String activeKid = rotateJson.path("active").path("kid").asText();
    String retiredKid = rotateJson.path("retired").path("kid").asText();
    String nextKid = rotateJson.path("next").path("kid").asText();
    Instant activatedAt = Instant.parse(rotateJson.path("active").path("activatedAt").asText());
    Instant rotationDueAt =
        Instant.parse(rotateJson.path("active").path("rotationDueAt").asText());
    Instant retiredUntil = Instant.parse(rotateJson.path("retired").path("retiredUntil").asText());

    assertThat(activeKid).isEqualTo(initial.next().kid());
    assertThat(retiredKid).isEqualTo(initial.active().kid());
    assertThat(nextKid).isNotIn(initial.active().kid(), initial.next().kid());
    assertThat(rotationDueAt).isAfter(activatedAt);
    assertThat(retiredUntil).isAfter(activatedAt);

    mockMvc.perform(get(signingKeysPath(tenantId))
            .with(user("admin").roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active.kid").value(activeKid))
        .andExpect(jsonPath("$.next.kid").value(nextKid))
        .andExpect(jsonPath("$.retired[0].kid").value(retiredKid))
        .andExpect(jsonPath("$.retired[0].status").value("RETIRED"));

    List<SecurityAuditEvent> rotatedEvents = auditEventRepository.findByTenant(tenantId, 50)
        .stream()
        .filter(event -> event.action() == SecurityAuditAction.KEY_ROTATED)
        .toList();
    assertThat(rotatedEvents).hasSize(1);
    SecurityAuditEvent event = rotatedEvents.getFirst();
    assertThat(event.tenantId()).isEqualTo(tenantId);
    assertThat(event.principal()).isEqualTo("admin");
    assertThat(event.details())
        .containsEntry("activeKid", activeKid)
        .containsEntry("retiredKid", retiredKid)
        .containsEntry("nextKid", nextKid)
        .doesNotContainKeys(
            "privateJwk",
            "privateJwkEncrypted",
            "privateKey",
            "publicJwk",
            "d",
            "p",
            "q",
            "dp",
            "dq",
            "qi");
    assertThat(event.details().values())
        .allSatisfy(value -> assertThat(value.toString()).doesNotContain("v1:"));
  }

  @Test
  void postRotateUnprovisionedTenantCreatesActiveAndNextWithoutRetiredKey() throws Exception {
    String tenantId = uniqueTenant();

    mockMvc.perform(post(signingKeysPath(tenantId) + "/rotate")
            .with(user("admin").roles("ADMIN"))
            .with(csrf()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.tenantId").value(tenantId))
        .andExpect(jsonPath("$.active.kid").isNotEmpty())
        .andExpect(jsonPath("$.active.status").value("ACTIVE"))
        .andExpect(jsonPath("$.next.kid").isNotEmpty())
        .andExpect(jsonPath("$.next.status").value("NEXT"))
        .andExpect(jsonPath("$.retired").value(nullValue()));

    mockMvc.perform(get(signingKeysPath(tenantId))
            .with(user("admin").roles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active.kid").isNotEmpty())
        .andExpect(jsonPath("$.next.kid").isNotEmpty())
        .andExpect(jsonPath("$.retired").isEmpty());
  }

  @Test
  void roleUserGetsForbiddenOnGetAndPost() throws Exception {
    String tenantId = uniqueTenant();
    signingKeyService.ensureProvisioned(tenantId);

    mockMvc.perform(get(signingKeysPath(tenantId))
            .with(user("alice").roles("USER")))
        .andExpect(status().isForbidden());

    mockMvc.perform(post(signingKeysPath(tenantId) + "/rotate")
            .with(user("alice").roles("USER"))
            .with(csrf()))
        .andExpect(status().isForbidden());
  }

  @Test
  void postWithoutCsrfAsAdminIsForbidden() throws Exception {
    String tenantId = uniqueTenant();
    signingKeyService.ensureProvisioned(tenantId);

    mockMvc.perform(post(signingKeysPath(tenantId) + "/rotate")
            .with(user("admin").roles("ADMIN")))
        .andExpect(status().isForbidden());
  }

  @Test
  void invalidTenantReturnsBadRequestOnGetAndPost() throws Exception {
    String invalidTenant = "bad.tenant";

    mockMvc.perform(get(signingKeysPath(invalidTenant))
            .with(user("admin").roles("ADMIN")))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.error").value("invalid_request"))
        .andExpect(jsonPath("$.error_description").value("Invalid tenant identifier"));

    mockMvc.perform(post(signingKeysPath(invalidTenant) + "/rotate")
            .with(user("admin").roles("ADMIN"))
            .with(csrf()))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.error").value("invalid_request"))
        .andExpect(jsonPath("$.error_description").value("Invalid tenant identifier"));
  }

  @Test
  void unauthenticatedGetRedirectsToLogin() throws Exception {
    String tenantId = uniqueTenant();

    mockMvc.perform(get(signingKeysPath(tenantId)))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl("/admin/login"));
  }

  private void assertNoPrivateJwkFields(String body) {
    for (String field : PRIVATE_JWK_FIELDS) {
      assertThat(body)
          .as("response JSON must not contain private JWK field %s", field)
          .doesNotContain("\"" + field + "\":");
    }
  }

  private static String signingKeysPath(String tenant) {
    return "/admin/tenants/" + tenant + "/signing-keys";
  }

  private static String uniqueTenant() {
    return "tenant-" + UUID.randomUUID();
  }
}
