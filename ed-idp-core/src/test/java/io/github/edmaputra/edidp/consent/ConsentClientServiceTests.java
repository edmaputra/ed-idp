package io.github.edmaputra.edidp.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;

/**
 * Unit tests for consent client lookup and redirect URI validation.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@ExtendWith(MockitoExtension.class)
class ConsentClientServiceTests {

  @Mock
  private RegisteredClientRepository registeredClientRepository;

  private ConsentClientService service;

  @BeforeEach
  void setUp() {
    service = new ConsentClientService(registeredClientRepository);
  }

  @Test
  void findClientReturnsEmptyForBlankClientId() {
    assertThat(service.findClient(null)).isEmpty();
    assertThat(service.findClient("  ")).isEmpty();
    verifyNoInteractions(registeredClientRepository);
  }

  @Test
  void findClientReturnsEmptyWhenRepositoryReturnsNull() {
    when(registeredClientRepository.findByClientId("unknown")).thenReturn(null);

    assertThat(service.findClient("unknown")).isEmpty();
  }

  @Test
  void findClientMapsRegisteredClientDetails() {
    RegisteredClient registeredClient = RegisteredClient.withId("uuid-1")
        .clientId("demo-client")
        .clientName("Demo Client")
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("http://client.example.com/callback")
        .scope("openid")
        .build();
    when(registeredClientRepository.findByClientId("demo-client")).thenReturn(registeredClient);

    ConsentClient client = service.findClient("demo-client").orElseThrow();

    assertThat(client.registeredClientId()).isEqualTo("uuid-1");
    assertThat(client.clientName()).isEqualTo("Demo Client");
    assertThat(client.redirectUris()).containsExactly("http://client.example.com/callback");
  }

  @Test
  void consentClientValidatesIdentifierAndCopiesRedirectUris() {
    assertThatThrownBy(() -> new ConsentClient(" ", "Demo", Set.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("registeredClientId");
    ConsentClient client = new ConsentClient("uuid-1", null, null);
    assertThat(client.redirectUris()).isEmpty();
  }

  @Test
  void isAllowedRedirectUriRejectsBlankAndDangerousUris() {
    ConsentClient client = new ConsentClient(
        "uuid-1",
        "Demo",
        Set.of("http://client.example.com/callback"));

    assertThat(service.isAllowedRedirectUri(client, null)).isFalse();
    assertThat(service.isAllowedRedirectUri(client, "  ")).isFalse();
    assertThat(service.isAllowedRedirectUri(client, "javascript:alert(1)")).isFalse();
    assertThat(service.isAllowedRedirectUri(client, "data:text/html,hi")).isFalse();
    assertThat(service.isAllowedRedirectUri(client, "vbscript:msgbox(1)")).isFalse();
    assertThat(service.isAllowedRedirectUri(client, "//evil.example/callback")).isFalse();
    assertThat(service.isAllowedRedirectUri(client, "/\\evil.example/callback")).isFalse();
    assertThat(service.isAllowedRedirectUri(client, "http://evil.example\\callback")).isFalse();
  }

  @Test
  void isAllowedRedirectUriAcceptsExactRegisteredUri() {
    ConsentClient client = new ConsentClient(
        "uuid-1",
        "Demo",
        Set.of("http://client.example.com/callback"));

    assertThat(service.isAllowedRedirectUri(client, "http://client.example.com/callback")).isTrue();
  }

  @Test
  void isAllowedRedirectUriAcceptsSameHostPolicyUri() {
    ConsentClient client = new ConsentClient(
        "uuid-1",
        "Demo",
        Set.of("http://client.example.com/callback"));

    assertThat(service.isAllowedRedirectUri(client, "http://client.example.com/other")).isTrue();
    assertThat(service.isAllowedRedirectUri(client, "http://attacker.example/other")).isFalse();
  }

  @Test
  void isAllowedRedirectUriRejectsUnparseableUri() {
    ConsentClient client = new ConsentClient(
        "uuid-1",
        "Demo",
        Set.of("http://client.example.com/callback"));

    assertThat(service.isAllowedRedirectUri(client, "http://[::1")).isFalse();
  }
}
