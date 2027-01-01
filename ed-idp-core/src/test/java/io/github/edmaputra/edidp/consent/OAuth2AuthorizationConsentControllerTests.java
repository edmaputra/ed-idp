package io.github.edmaputra.edidp.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.ui.ConcurrentModel;
import org.springframework.ui.Model;

/**
 * Unit tests for the OAuth2 interactive consent controller.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@ExtendWith(MockitoExtension.class)
class OAuth2AuthorizationConsentControllerTests {

  @Mock
  private AuthorizationConsentService authorizationConsentService;

  @Mock
  private ConsentClientService consentClientService;

  @Mock
  private Authentication authentication;

  private OAuth2AuthorizationConsentController controller;

  @BeforeEach
  void setUp() {
    controller = new OAuth2AuthorizationConsentController(
        authorizationConsentService,
        consentClientService);
  }

  @Test
  void denyActionRedirectsToRedirectUriWithAccessDeniedError() {
    when(authentication.getName()).thenReturn("demo-user");

    String view = controller.approveConsent(
        "demo-client",
        "http://client.example.com/callback",
        "openid profile email",
        "test-state",
        new String[]{"openid"},
        "deny",
        authentication);

    assertThat(view).contains("redirect:http://client.example.com/callback");
    assertThat(view).contains("error=access_denied");
    assertThat(view).contains("state=test-state");
    verify(authorizationConsentService).denyConsent("demo-user", "demo-client", "user_denied");
    verify(authorizationConsentService, never()).approveConsent(any(), any());
  }

  @Test
  void approveActionOnlyApprovesSubmittedScopes() {
    when(authentication.getName()).thenReturn("demo-user");
    stubAllowedClient("demo-client", "internal-uuid-123", "http://client.example.com/callback");

    String view = controller.approveConsent(
        "demo-client",
        "http://client.example.com/callback",
        "openid profile email",
        "xyz-state",
        new String[]{"openid", "profile"},
        "approve",
        authentication);

    ArgumentCaptor<CheckConsentCommand> captor = ArgumentCaptor.forClass(CheckConsentCommand.class);
    verify(authorizationConsentService).approveConsent(captor.capture(), eq("demo-client"));

    CheckConsentCommand captured = captor.getValue();
    assertThat(captured.principalName()).isEqualTo("demo-user");
    assertThat(captured.registeredClientId()).isEqualTo("internal-uuid-123");
    assertThat(captured.requestedScopes()).containsExactlyInAnyOrder("openid", "profile");

    assertThat(view).contains("redirect:/oauth2/authorize");
    assertThat(view).contains("client_id=demo-client");
    assertThat(view).contains("scope=openid%20profile");
    assertThat(view).contains("consent_approved=true");
    assertThat(view).contains("state=xyz-state");
  }

  @Test
  void approveActionWithEmptyScopesRedirectsWithAccessDeniedError() {
    when(authentication.getName()).thenReturn("demo-user");
    stubAllowedClient("demo-client", "internal-uuid-123", "http://client.example.com/callback");

    String view = controller.approveConsent(
        "demo-client",
        "http://client.example.com/callback",
        "openid profile",
        "xyz-state",
        new String[]{},
        "approve",
        authentication);

    assertThat(view).contains("redirect:http://client.example.com/callback");
    assertThat(view).contains("error=access_denied");
    verify(authorizationConsentService).denyConsent("demo-user", "demo-client", "empty_scopes");
    verify(authorizationConsentService, never()).approveConsent(any(), any());
  }

  @Test
  void consentFormForUnknownClientReturnsConsentError() {
    when(authentication.getName()).thenReturn("demo-user");
    when(consentClientService.findClient("unknown-client")).thenReturn(Optional.empty());

    Model model = new ConcurrentModel();
    String view = controller.consentForm(
        "unknown-client",
        "openid",
        null,
        "http://client.example.com/callback",
        "state",
        authentication,
        model);

    assertThat(view).isEqualTo("consent-error");
    assertThat(model.getAttribute("error")).isEqualTo("Unknown client");
  }

  @Test
  void consentFormForPreviouslyAuthorizedUserRedirectsToAuthorize() {
    when(authentication.getName()).thenReturn("demo-user");
    stubAllowedClient("demo-client", "uuid-456", "http://client.example.com/callback");
    when(authorizationConsentService.checkConsent(any()))
        .thenReturn(ConsentDecisionResult.noConsentNeeded(Set.of("openid")));

    Model model = new ConcurrentModel();
    String view = controller.consentForm(
        "demo-client",
        "openid",
        null,
        "http://client.example.com/callback",
        "test-state",
        authentication,
        model);

    assertThat(view).contains("redirect:/oauth2/authorize");
    assertThat(view).contains("client_id=demo-client");
    assertThat(view).contains("scope=openid");
  }

  @Test
  void consentFormWithNullClientNameFallsBackToClientId() {
    when(authentication.getName()).thenReturn("demo-user");
    ConsentClient client = new ConsentClient(
        "uuid-789",
        null,
        Set.of("http://client.example.com/callback"));
    when(consentClientService.findClient("demo-client")).thenReturn(Optional.of(client));
    when(consentClientService.isAllowedRedirectUri(client, "http://client.example.com/callback"))
        .thenReturn(true);
    when(authorizationConsentService.checkConsent(any()))
        .thenReturn(ConsentDecisionResult.consentNeeded());

    Model model = new ConcurrentModel();
    String view = controller.consentForm(
        "demo-client",
        null,
        "read write",
        "http://client.example.com/callback",
        null,
        authentication,
        model);

    assertThat(view).isEqualTo("authorize-consent");
    assertThat(model.getAttribute("clientId")).isEqualTo("demo-client");
    assertThat(model.getAttribute("clientName")).isEqualTo("demo-client");
    assertThat(model.getAttribute("state")).isEqualTo("");
    @SuppressWarnings("unchecked")
    Set<String> scopes = (Set<String>) model.getAttribute("requestedScopes");
    assertThat(scopes).containsExactlyInAnyOrder("read", "write");
  }

  @Test
  void approveConsentForUnknownClientReturnsConsentError() {
    when(authentication.getName()).thenReturn("demo-user");
    when(consentClientService.findClient("unknown-client")).thenReturn(Optional.empty());

    String view = controller.approveConsent(
        "unknown-client",
        "http://client.example.com/callback",
        "read",
        "xyz",
        new String[]{"read"},
        "approve",
        authentication);

    assertThat(view).isEqualTo("consent-error");
  }

  @Test
  void consentFormWithUnpermittedRedirectUriReturnsConsentError() {
    when(authentication.getName()).thenReturn("demo-user");
    ConsentClient client = new ConsentClient(
        "uuid-123",
        "Demo Client",
        Set.of("http://client.example.com/callback"));
    when(consentClientService.findClient("demo-client")).thenReturn(Optional.of(client));
    when(consentClientService.isAllowedRedirectUri(client, "http://attacker.com/steal-code"))
        .thenReturn(false);

    Model model = new ConcurrentModel();
    String view = controller.consentForm(
        "demo-client",
        "openid",
        null,
        "http://attacker.com/steal-code",
        "state123",
        authentication,
        model);

    assertThat(view).isEqualTo("consent-error");
    assertThat(model.getAttribute("error")).isEqualTo("Invalid or unpermitted redirect_uri");
  }

  @Test
  void approveConsentWithUnpermittedRedirectUriReturnsConsentError() {
    when(authentication.getName()).thenReturn("demo-user");
    ConsentClient client = new ConsentClient(
        "uuid-123",
        "Demo Client",
        Set.of("http://client.example.com/callback"));
    when(consentClientService.findClient("demo-client")).thenReturn(Optional.of(client));
    when(consentClientService.isAllowedRedirectUri(client, "http://attacker.com/steal-code"))
        .thenReturn(false);

    String view = controller.approveConsent(
        "demo-client",
        "http://attacker.com/steal-code",
        "openid",
        "state123",
        new String[]{"openid"},
        "approve",
        authentication);

    assertThat(view).isEqualTo("consent-error");
    verify(authorizationConsentService, never()).approveConsent(any(), any());
  }

  private void stubAllowedClient(String clientId, String registeredClientId, String redirectUri) {
    ConsentClient client = new ConsentClient(
        registeredClientId,
        "Demo Client",
        Set.of(redirectUri));
    when(consentClientService.findClient(clientId)).thenReturn(Optional.of(client));
    when(consentClientService.isAllowedRedirectUri(client, redirectUri)).thenReturn(true);
  }
}
