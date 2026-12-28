package io.github.edmaputra.edidp.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.RSAKey;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Unit tests for {@link RsaSigningKeyGenerator}.
 *
 * @author edmaputra
 * @since 0.0.1
 */
class RsaSigningKeyGeneratorTests {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private static final List<String> PRIVATE_JWK_FIELDS =
      List.of("d", "p", "q", "dp", "dq", "qi");

  private static final List<String> PUBLIC_PROHIBITED_FIELDS =
      List.of("d", "p", "q", "dp", "dq", "qi", "oth");

  @Test
  void generateRsaKeyProducesPrivateRs256KeyWithKid() {
    RSAKey key = RsaSigningKeyGenerator.generateRsaKey();

    assertThat(key.getKeyID()).isNotBlank();
    assertThat(key.getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
    assertThat(key.getKeyUse()).isNotNull();
    assertThat(key.isPrivate()).isTrue();
    assertThat(key.size()).isEqualTo(2048);
  }

  @Test
  void toPublicJwkJsonOmitsPrivateFieldsAndParsesBackToPublicRsaKey() {
    RSAKey key = RsaSigningKeyGenerator.generateRsaKey();

    String publicJson = RsaSigningKeyGenerator.toPublicJwkJson(key);
    JsonNode node = OBJECT_MAPPER.readTree(publicJson);

    assertThat(node.path("kid").asText()).isEqualTo(key.getKeyID());
    assertThat(node.path("alg").asText()).isEqualTo("RS256");
    assertThat(node.path("kty").asText()).isEqualTo("RSA");
    assertThat(node.has("n")).isTrue();
    assertThat(node.has("e")).isTrue();
    for (String privateField : PUBLIC_PROHIBITED_FIELDS) {
      assertThat(node.has(privateField))
          .as("public JWK must not contain %s", privateField)
          .isFalse();
    }

    RSAKey parsed = RsaSigningKeyGenerator.parseRsaKey(publicJson);
    assertThat(parsed.isPrivate()).isFalse();
    assertThat(parsed.getKeyID()).isEqualTo(key.getKeyID());
    assertThat(parsed.getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
    assertThat(parsed.getModulus()).isEqualTo(key.getModulus());
  }

  @Test
  void toPrivateJwkJsonContainsPrivateFieldsAndParsesBackToPrivateRsaKey() {
    RSAKey key = RsaSigningKeyGenerator.generateRsaKey();

    String privateJson = RsaSigningKeyGenerator.toPrivateJwkJson(key);
    JsonNode node = OBJECT_MAPPER.readTree(privateJson);

    for (String privateField : PRIVATE_JWK_FIELDS) {
      assertThat(node.has(privateField))
          .as("private JWK must contain %s", privateField)
          .isTrue();
    }

    RSAKey parsed = RsaSigningKeyGenerator.parseRsaKey(privateJson);
    assertThat(parsed.isPrivate()).isTrue();
    assertThat(parsed.getKeyID()).isEqualTo(key.getKeyID());
    assertThat(parsed.getModulus()).isEqualTo(key.getModulus());
    assertThat(parsed.getPrivateExponent()).isEqualTo(key.getPrivateExponent());
  }

  @Test
  void parseRsaKeyRejectsMalformedJson() {
    assertThatThrownBy(() -> RsaSigningKeyGenerator.parseRsaKey("not-json"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parseRsaKeyRejectsNonRsaJwk() {
    String symmetricJwk = "{\"kty\":\"oct\",\"k\":\"c2VjcmV0\"}";

    assertThatThrownBy(() -> RsaSigningKeyGenerator.parseRsaKey(symmetricJwk))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
