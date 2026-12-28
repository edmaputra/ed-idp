package io.github.edmaputra.edidp.keys;

/**
 * Port for encrypting and decrypting private JWK material at rest.
 *
 * @author edmaputra
 * @since 0.0.1
 */
public interface PrivateKeyCipher {

  /**
   * Encrypts private key material for storage.
   *
   * @param plaintext private JWK JSON or other private key material
   * @return versioned encrypted payload
   */
  String encrypt(String plaintext);

  /**
   * Decrypts stored private key material.
   *
   * @param encrypted versioned encrypted payload produced by {@link #encrypt(String)}
   * @return original plaintext
   * @throws PrivateKeyCipherException if the payload is malformed, tampered, or encrypted with
   *     a different key
   */
  String decrypt(String encrypted);
}
