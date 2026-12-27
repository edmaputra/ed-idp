package io.github.edmaputra.edidp.keys;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.text.ParseException;
import java.util.Objects;
import java.util.UUID;

/**
 * Utility for generating RSA-2048 signing keys and serializing or parsing them as JWK JSON.
 *
 * @author edmaputra
 * @since 0.0.1
 */
public final class RsaSigningKeyGenerator {

  private static final int RSA_KEY_SIZE = 2048;

  private RsaSigningKeyGenerator() {
  }

  /**
   * Generates a new private RSA-2048 JWK with a random UUID key identifier and {@code RS256}
   * algorithm.
   *
   * @return generated RSA signing key
   */
  public static RSAKey generateRsaKey() {
    try {
      KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
      keyPairGenerator.initialize(RSA_KEY_SIZE);
      KeyPair keyPair = keyPairGenerator.generateKeyPair();
      return new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
          .privateKey((RSAPrivateKey) keyPair.getPrivate())
          .keyID(UUID.randomUUID().toString())
          .keyUse(KeyUse.SIGNATURE)
          .algorithm(JWSAlgorithm.RS256)
          .build();
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("RSA key generation is not available", exception);
    }
  }

  /**
   * Serializes the public portion of an RSA JWK, stripping all private fields.
   *
   * @param rsaKey RSA key containing public and optionally private material
   * @return public JWK JSON string
   */
  public static String toPublicJwkJson(RSAKey rsaKey) {
    Objects.requireNonNull(rsaKey, "rsaKey must not be null");
    return rsaKey.toPublicJWK().toJSONString();
  }

  /**
   * Serializes the full private RSA JWK JSON for encrypted-at-rest storage.
   *
   * @param rsaKey private RSA key
   * @return private JWK JSON string
   */
  public static String toPrivateJwkJson(RSAKey rsaKey) {
    Objects.requireNonNull(rsaKey, "rsaKey must not be null");
    return rsaKey.toJSONString();
  }

  /**
   * Parses an RSA JWK JSON string.
   *
   * @param jwkJson JWK JSON string
   * @return parsed RSA key
   * @throws IllegalArgumentException if the JSON is malformed or does not represent an RSA key
   */
  public static RSAKey parseRsaKey(String jwkJson) {
    Objects.requireNonNull(jwkJson, "jwkJson must not be null");
    try {
      JWK jwk = JWK.parse(jwkJson);
      if (!(jwk instanceof RSAKey rsaKey)) {
        throw new IllegalArgumentException("JWK is not an RSA key");
      }
      return rsaKey;
    } catch (ParseException exception) {
      throw new IllegalArgumentException("Failed to parse RSA JWK", exception);
    }
  }
}
