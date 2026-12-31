package io.github.edmaputra.edidp.ui.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import io.github.edmaputra.edidp.ui.UiApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Integration tests verifying Admin Console role separation: management routes require
 * {@code ROLE_ADMIN}, profile self-service remains available to {@code ROLE_USER}, and login
 * lands each role on its appropriate landing page.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@SpringBootTest(
    classes = UiApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = {
        "edidp.ui.enabled=true",
        "edidp.seeding.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:ui_security_authorization;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
    }
)
class UiSecurityAuthorizationIntegrationTests {

  private final WebApplicationContext context;

  private MockMvc mockMvc;

  @Autowired
  UiSecurityAuthorizationIntegrationTests(WebApplicationContext context) {
    this.context = context;
  }

  @BeforeEach
  void setUp() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context)
        .apply(springSecurity())
        .build();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "/admin/clients",
      "/admin/clients/table",
      "/admin/users",
      "/admin/users/table",
      "/admin/rbac",
      "/admin/rbac/roles/table",
      "/admin/tenants",
      "/admin/tenants/table",
      "/admin/api/users",
      "/admin/api/clients",
      "/admin/api/tenants",
      "/admin/api/roles",
      "/admin/api/groups",
      "/admin/api/permissions",
      "/admin/unknown-management-page"
  })
  void roleUserIsForbiddenFromAdminManagementRoutes(String path) throws Exception {
    mockMvc.perform(get(path).with(user("demo-user@example.com").roles("USER")))
        .andExpect(status().isForbidden());
  }

  @Test
  void roleUserIsForbiddenFromCsrfProtectedManagementPosts() throws Exception {
    mockMvc.perform(post("/admin/users")
            .with(user("demo-user@example.com").roles("USER"))
            .with(csrf())
            .param("username", "new-user")
            .param("password", "password"))
        .andExpect(status().isForbidden());

    mockMvc.perform(post("/admin/clients")
            .with(user("demo-user@example.com").roles("USER"))
            .with(csrf())
            .param("clientId", "new-client"))
        .andExpect(status().isForbidden());

    mockMvc.perform(post("/admin/rbac/roles")
            .with(user("demo-user@example.com").roles("USER"))
            .with(csrf())
            .param("name", "AUDITOR"))
        .andExpect(status().isForbidden());

    mockMvc.perform(post("/admin/api/users")
            .with(user("demo-user@example.com").roles("USER"))
            .with(csrf())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void roleUserCanAccessProfilePageAndProfileUpdate() throws Exception {
    mockMvc.perform(get("/admin/profile")
            .with(user("demo-user@example.com").roles("USER")))
        .andExpect(status().isOk())
        .andExpect(view().name("admin/profile/index"));

    mockMvc.perform(post("/admin/profile/update")
            .with(user("demo-user@example.com").roles("USER"))
            .with(csrf())
            .param("fullName", "Demo User")
            .param("department", "Engineering"))
        .andExpect(status().isOk())
        .andExpect(view().name("admin/profile/index :: profileCard"));
  }

  @Test
  void roleUserCanAccessDashboardLanding() throws Exception {
    mockMvc.perform(get("/admin/dashboard")
            .with(user("demo-user@example.com").roles("USER")))
        .andExpect(status().isOk())
        .andExpect(view().name("admin/dashboard"));

    mockMvc.perform(get("/admin").with(user("demo-user@example.com").roles("USER")))
        .andExpect(status().isOk())
        .andExpect(view().name("admin/dashboard"));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "/admin",
      "/admin/dashboard",
      "/admin/clients",
      "/admin/users",
      "/admin/rbac",
      "/admin/tenants",
      "/admin/api/users",
      "/admin/api/clients",
      "/admin/api/tenants",
      "/admin/api/roles",
      "/admin/api/groups",
      "/admin/api/permissions",
      "/admin/profile"
  })
  void roleAdminCanAccessManagementRoutesAndProfile(String path) throws Exception {
    mockMvc.perform(get(path).with(user("admin").roles("ADMIN")))
        .andExpect(status().isOk());
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "/admin/dashboard",
      "/admin/clients",
      "/admin/users",
      "/admin/rbac",
      "/admin/tenants",
      "/admin/api/users",
      "/admin/profile"
  })
  void unauthenticatedRequestsRedirectToLogin(String path) throws Exception {
    mockMvc.perform(get(path))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl("/admin/login"));
  }

  @Test
  void loginLandsOnDashboardForUserAndAdmin() throws Exception {
    MockHttpSession userSession = new MockHttpSession();
    mockMvc.perform(post("/admin/login")
            .session(userSession)
            .param("username", "demo-user@example.com")
            .param("password", "demo-password")
            .with(csrf()))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl("/admin/dashboard"));

    mockMvc.perform(get("/admin/dashboard").session(userSession))
        .andExpect(status().isOk())
        .andExpect(view().name("admin/dashboard"));

    mockMvc.perform(get("/admin/profile").session(userSession))
        .andExpect(status().isOk());

    MockHttpSession adminSession = new MockHttpSession();
    mockMvc.perform(post("/admin/login")
            .session(adminSession)
            .param("username", "admin@example.com")
            .param("password", "admin-password")
            .with(csrf()))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl("/admin/dashboard"));

    mockMvc.perform(get("/admin/dashboard").session(adminSession))
        .andExpect(status().isOk());
  }
}
