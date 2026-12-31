package io.github.edmaputra.edidp.ui.security;

import io.github.edmaputra.edidp.oauth.mfa.MfaAuthenticationSuccessHandler;
import io.github.edmaputra.edidp.oauth.mfa.MfaChallengeService;
import io.github.edmaputra.edidp.ui.UiProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

/**
 * Dedicated Security Filter Chain for the Admin Console UI.
 * Intercepts requests under the admin base path (e.g. /admin/**) and static assets (/ui-assets/**),
 * providing form-based authentication and CSRF protection. Management routes require
 * {@code ROLE_ADMIN}, while the dashboard and self-service profile remain available to
 * {@code ROLE_USER}.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@Configuration
@ConditionalOnProperty(name = "edidp.ui.enabled", havingValue = "true")
public class UiSecurityConfig {

  private final UiProperties uiProperties;

  public UiSecurityConfig(UiProperties uiProperties) {
    this.uiProperties = uiProperties;
  }

  @Bean
  @Order(3) // Runs before defaultSecurityFilterChain (@Order(5)) in ed-idp-core
  SecurityFilterChain adminUiSecurityFilterChain(
      HttpSecurity http,
      ObjectProvider<MfaChallengeService> mfaChallengeServiceProvider) throws Exception {
    String basePath = uiProperties.basePath();
    String pattern = basePath + "/**";
    String loginPath = basePath + "/login";
    String dashboardPath = basePath + "/dashboard";
    String signingKeysPath = basePath + "/tenants/*/signing-keys";
    String signingKeysSubPath = signingKeysPath + "/**";
    MfaChallengeService mfaChallengeService = mfaChallengeServiceProvider.getIfAvailable();

    var matcher = PathPatternRequestMatcher.withDefaults();

    http
        .securityMatcher(new OrRequestMatcher(
            matcher.matcher(basePath),
            matcher.matcher(pattern),
            matcher.matcher("/ui-assets/**"),
            matcher.matcher("/login"),
            matcher.matcher("/")
        ))
        .authorizeHttpRequests(authorize -> authorize
            .requestMatchers(
                matcher.matcher("/ui-assets/**"),
                matcher.matcher(loginPath),
                matcher.matcher("/login"),
                matcher.matcher("/"))
                .permitAll()
            .requestMatchers(
                matcher.matcher(basePath),
                matcher.matcher(basePath + "/"),
                matcher.matcher(dashboardPath),
                matcher.matcher(dashboardPath + "/**"),
                matcher.matcher(basePath + "/profile"),
                matcher.matcher(basePath + "/profile/**"))
                .hasAnyRole("ADMIN", "USER")
            .requestMatchers(
                matcher.matcher(signingKeysPath),
                matcher.matcher(signingKeysSubPath))
                .hasRole("ADMIN")
            .requestMatchers(
                matcher.matcher(basePath + "/clients"),
                matcher.matcher(basePath + "/clients/**"),
                matcher.matcher(basePath + "/users"),
                matcher.matcher(basePath + "/users/**"),
                matcher.matcher(basePath + "/rbac"),
                matcher.matcher(basePath + "/rbac/**"),
                matcher.matcher(basePath + "/tenants"),
                matcher.matcher(basePath + "/tenants/**"),
                matcher.matcher(basePath + "/api"),
                matcher.matcher(basePath + "/api/**"))
                .hasRole("ADMIN")
            .anyRequest().denyAll()
        );

    if (mfaChallengeService != null) {
      http.formLogin(form -> form
          .loginPage(loginPath)
          .successHandler(new MfaAuthenticationSuccessHandler(
              mfaChallengeService,
              new HttpSessionSecurityContextRepository(),
              "/login/mfa-challenge",
              dashboardPath))
          .permitAll()
      );
    } else {
      http.formLogin(form -> form
          .loginPage(loginPath)
          .defaultSuccessUrl(dashboardPath, true)
          .permitAll()
      );
    }

    http.logout(logout -> logout
        .logoutUrl(basePath + "/logout")
        .logoutSuccessUrl(loginPath + "?logout")
        .permitAll()
    );

    return http.build();
  }
}
