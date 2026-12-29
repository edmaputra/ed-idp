package io.github.edmaputra.edidp.ui.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import io.github.edmaputra.edidp.keys.SigningKeyRotationResult;
import io.github.edmaputra.edidp.keys.SigningKeyService;
import io.github.edmaputra.edidp.keys.SigningKeySummary;

/**
 * Admin REST controller exposing tenant signing-key status and immediate rotation operations.
 *
 * <p>Responses contain public key metadata only; private JWK material is never exposed.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@RestController
@RequestMapping("${edidp.ui.base-path:/admin}/tenants/{tenant}/signing-keys")
public class AdminSigningKeyController {

  private static final Logger log = LoggerFactory.getLogger(AdminSigningKeyController.class);

  private final SigningKeyService signingKeyService;

  public AdminSigningKeyController(SigningKeyService signingKeyService) {
    this.signingKeyService =
        Objects.requireNonNull(signingKeyService, "signingKeyService must not be null");
  }

  @GetMapping
  public SigningKeySummary status(@PathVariable String tenant) {
    return signingKeyService.status(tenant);
  }

  @PostMapping("/rotate")
  public SigningKeyRotationResult rotate(@PathVariable String tenant) {
    return signingKeyService.rotateNow(tenant);
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<ErrorResponse> handleInvalidTenant(
      IllegalArgumentException exception,
      HttpServletRequest request) {
    log.warn(
        "Rejected signing key admin request path={} reason={}",
        request.getRequestURI(),
        exception.getMessage());
    return ResponseEntity.badRequest()
        .body(new ErrorResponse("invalid_request", "Invalid tenant identifier"));
  }

  /**
   * Error payload for rejected tenant identifiers.
   *
   * @param error OAuth-style error code
   * @param error_description human-readable error description
   *
   * @author edmaputra
   * @since 0.0.1
   */
  record ErrorResponse(String error, String error_description) {
  }
}
