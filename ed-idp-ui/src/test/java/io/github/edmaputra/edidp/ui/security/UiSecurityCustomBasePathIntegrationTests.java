package io.github.edmaputra.edidp.ui.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import io.github.edmaputra.edidp.ui.UiApplication;
import io.github.edmaputra.edidp.ui.UiProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Integration tests verifying the Admin Console security rules honor a custom
 * {@code edidp.ui.base-path}.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@SpringBootTest(
    classes = UiApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = {
        "edidp.ui.enabled=true",
        "edidp.ui.base-path=/console",
        "edidp.seeding.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:ui_security_custom_base_path;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
    }
)
class UiSecurityCustomBasePathIntegrationTests {

  private final WebApplicationContext context;
  private final UiProperties uiProperties;

  private MockMvc mockMvc;

  @Autowired
  UiSecurityCustomBasePathIntegrationTests(WebApplicationContext context, UiProperties uiProperties) {
    this.context = context;
    this.uiProperties = uiProperties;
  }

  @BeforeEach
  void setUp() {
    mockMvc = MockMvcBuilders.webAppContextSetup(context)
        .apply(springSecurity())
        .build();
  }

  @Test
  void customBasePathEnforcesAdminRoutesAndAllowsProfileForUser() throws Exception {
    assertThat(uiProperties.basePath()).isEqualTo("/console");
    mockMvc.perform(get("/console/users").with(user("demo-user@example.com").roles("USER")))
        .andExpect(status().isForbidden());

    mockMvc.perform(get("/console/api/users").with(user("demo-user@example.com").roles("USER")))
        .andExpect(status().isForbidden());

    mockMvc.perform(get("/console/profile").with(user("demo-user@example.com").roles("USER")))
        .andExpect(status().isOk())
        .andExpect(view().name("admin/profile/index"));

    mockMvc.perform(get("/console/dashboard").with(user("demo-user@example.com").roles("USER")))
        .andExpect(status().isOk())
        .andExpect(view().name("admin/dashboard"));

    mockMvc.perform(get("/console/dashboard").with(user("admin").roles("ADMIN")))
        .andExpect(status().isOk());

    mockMvc.perform(get("/console/clients"))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl("/console/login"));
  }
}
