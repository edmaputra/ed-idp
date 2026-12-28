package io.github.edmaputra.edidp.keys;

/**
 * Raised when private key material cannot be encrypted or decrypted safely.
 *
 * @author edmaputra
 * @since 0.0.1
 */
public class PrivateKeyCipherException extends IllegalStateException {

  private static final long serialVersionUID = 1L;

  public PrivateKeyCipherException(String message) {
    super(message);
  }

  public PrivateKeyCipherException(String message, Throwable cause) {
    super(message, cause);
  }
}
